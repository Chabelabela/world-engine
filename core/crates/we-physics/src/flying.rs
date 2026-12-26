//! What makes a ship fly (M5a): engines and what they burn, all that steers it, the air, parachutes and legs.
//!
//! Everything here is worked out anew every step, in the ship's frame. What slows a ship down the faster it goes (air on
//! its skin and wings, parachutes, the damping of its legs) is not a force but a matrix to solve for along with the
//! motion, as in water, so that it can't shake a ship however strong it is.

use crate::air::{self, Air, Panel, SEA_PRESSURE};
use crate::blocks::ShipMass;
use crate::floating::{Effect, Moving};
use crate::heat::Heat;
use crate::hull::Hull;
use crate::parts::{ENDLESS, OXIDIZER_SHARE, Parts, Propellant, Tank};
use crate::six::{Six, halves, six};
use crate::steering::{self, Aim, Steering, Turning};
use rapier3d_f64::prelude::{MassProperties, Pose, Rotation, Vector};
use std::collections::HashMap;
use std::sync::Arc;

/// What pushes a wing aside in air, as a share of ½ρv² times its area: so much for each unit of the sine of the angle
/// it meets the air at, up to where it stalls. From there on it grows but slowly.
const LIFT: f64 = 3.8;
const STALL: f64 = 1.1;
const STALLED: f64 = 0.3;
/// A flat plate is pushed square to itself, so backwards, too. Air that flows round the front edge of a wing pulls that
/// forwards, and makes up for so much of it until the wing stalls.
const SUCTION: f64 = 0.8;
/// What always holds a wing back.
const WING_SLIDE: f64 = 0.02;
/// Air does nothing to a ship that is slower than this, in m/s, or whose ½ρv² is below the second, in pascals.
const CALM: f64 = 0.3;
const FAINT: f64 = 0.05;
/// The push of air on the skin is worked out again when speed, spin or density differ by this share.
const STALE: f64 = 0.02;
/// Seconds a parachute takes to open, and the wind it needs for it, as ½ρv² in pascals.
const OPENING: f64 = 2.0;
const FILLS: f64 = 5.0;
/// A leg is pressed in by a quarter of its stroke at rest on the home planet.
const REST: f64 = 0.25;
/// Pressed in all the way it gets this many times as stiff, and it damps so much of what would swing.
const BOTTOM: f64 = 10.0;
const DAMPING: f64 = 1.4;
const GRAVITY: f64 = 9.81;
/// How hard feet hold on to the ground, as a share of what they carry, and how stiffly, in rad/s.
const GRIP: f64 = 0.8;
const HOLD: f64 = 10.0;
/// What holds a free wheel back, as a share of what it carries.
const ROLLING: f64 = 0.015;

fn vector(v: [f64; 3]) -> Vector {
    Vector::new(v[0], v[1], v[2])
}

/// What a ship is told to do besides what its engines are set to.
pub(crate) struct Orders<'a> {
    pub steering: &'a Steering,
    pub aim: Option<&'a Aim>,
    pub held: &'a mut Option<Rotation>,
}

/// A place on the ground that a leg reaches: how far it is, and which way is up from it.
pub(crate) type Found = (f64, Vector);

/// What there is to steer with, about each axis of the ship, in N·m.
#[derive(Clone, Copy, Default)]
struct Able {
    wheels: f64,
    /// Engines and control surfaces.
    moves: Vector,
    jets: Vector,
}

/// A wing or control surface in the air.
struct Flap {
    arm: Vector,
    normal: Vector,
    /// How it moves through the air.
    flow: Vector,
    /// ½ρ·|flow|·area.
    k: f64,
    /// How far it can turn.
    turns: f64,
}

/// What a wing is pushed aside with for each unit of the sine of the angle it meets the air at, if that is `sine`.
fn slope(sine: f64) -> f64 {
    if sine * LIFT <= STALL {
        LIFT
    } else {
        (STALL + STALLED * sine) / sine
    }
}

impl Flap {
    /// Across the plate once it has turned by `angle`: about the axis in it that is square to the air's way past it.
    fn turned(&self, angle: f64) -> Vector {
        let along = self.along();
        if angle == 0.0 || along.length() < 1e-9 {
            return self.normal;
        }
        self.normal * angle.cos() + along.normalize() * angle.sin()
    }

    /// The air's way past it, in the plate.
    fn along(&self) -> Vector {
        self.flow - self.normal * self.normal.dot(self.flow)
    }

    /// The torque it gives for each radian it turns, while that is little.
    fn grip(&self) -> Vector {
        self.arm.cross(self.normal) * (-self.k * LIFT * self.along().length())
    }

    /// Adds what the air does to it to `drag`, its plate being square to `normal`. What pulls it forwards is returned.
    fn resist(&self, normal: Vector, drag: &mut Six) -> Vector {
        let speed = self.flow.length();
        let across = normal.dot(self.flow);
        let sine = across.abs() / speed;
        let k = self.k * slope(sine);
        drag.along(normal, self.arm, k);
        drag.point(self.arm, self.k * WING_SLIDE);
        let attached = (3.0 - 2.0 * sine * LIFT / STALL).clamp(0.0, 1.0);
        let along = (self.flow - normal * across).normalize_or_zero();
        along * (SUCTION * attached * k * across * across / speed)
    }
}

/// An engine that runs.
struct Running {
    arm: Vector,
    /// Which way it pushes, and how hard, in newtons.
    way: Vector,
    push: f64,
    swivel: f64,
}

impl Running {
    /// How it leans if about each axis such a share of all there is to steer with is wanted.
    fn lean(&self, shares: Vector) -> Vector {
        let reach = self.arm.length();
        if self.swivel == 0.0 || reach < 1e-6 {
            return Vector::ZERO;
        }
        let to = shares.cross(self.arm) / reach;
        let to = to - self.way * to.dot(self.way);
        to * (self.swivel / to.length().max(1.0))
    }
}

/// What makes a ship fly does so much in this step, in the ship's frame.
pub(crate) struct Flown {
    pub force: Vector,
    /// About its centre of mass.
    pub torque: Vector,
    /// The force and torque against its motion through the air, for each m/s and rad/s of it; `None` without air.
    pub drag: Option<Six>,
    /// Whether there is anything at all.
    pub any: bool,
}

/// The push of air on the skin, and what it was worked out for.
struct Push {
    flow: Vector,
    spin: Vector,
    middle: Vector,
    density: f64,
    drag: Six,
}

/// What a ship has to fly with, and what it remembers from step to step.
#[derive(Default)]
pub(crate) struct Flying {
    pub air: Option<Air>,
    parts: Parts,
    tanks: Vec<Tank>,
    /// How hard each engine really burns, by what is in its tanks.
    burning: Vec<f64>,
    /// Where its parts pushed the ship in this step, and how hard, in the ship's frame, if `tells`.
    pub did: Vec<(Vector, Vector)>,
    pub tells: bool,
    /// What gas jets took since tanks were last drawn from, in kg, by the number of their tanks.
    jetted: Vec<(u32, f64)>,
    /// Kilograms burnt since the ship was last weighed.
    burnt: f64,
    panels: Option<Vec<Panel>>,
    push: Option<Push>,
    /// How far each parachute is open, 0 to 1.
    open: Vec<f64>,
    /// Where each foot stands in the world.
    feet: Vec<Option<Vector>>,
    pub heat: Heat,
}

impl Flying {
    /// Puts parts to work; false if they already do just that.
    pub fn fit(&mut self, parts: &Parts) -> bool {
        if self.parts == *parts {
            return false;
        }
        let same = |a: &[f64; 3], b: &[f64; 3]| a == b;
        self.open = parts
            .chutes
            .iter()
            .map(|c| {
                let old = self
                    .parts
                    .chutes
                    .iter()
                    .position(|o| same(&o.point, &c.point));
                old.map_or(0.0, |i| self.open[i])
            })
            .collect();
        self.feet = parts
            .legs
            .iter()
            .map(|l| {
                let old = self
                    .parts
                    .legs
                    .iter()
                    .position(|o| same(&o.point, &l.point));
                old.and_then(|i| self.feet[i])
            })
            .collect();
        self.burning = parts.engines.iter().map(|_| 0.0).collect();
        self.parts = parts.clone();
        true
    }

    pub fn parts(&self) -> &Parts {
        &self.parts
    }

    /// The ship has these tanks from now on. Those it had before keep what is in them.
    pub fn set_tanks(&mut self, tanks: &[Tank]) {
        let had: HashMap<([i32; 3], Propellant), f64> = self
            .tanks
            .iter()
            .map(|t| ((t.pos, t.holds), t.amount))
            .collect();
        self.tanks = tanks
            .iter()
            .map(|t| Tank {
                amount: had
                    .get(&(t.pos, t.holds))
                    .map_or(t.amount, |a| a.min(t.capacity)),
                ..*t
            })
            .collect();
        self.burnt = f64::INFINITY;
    }

    pub fn tanks(&self) -> &[Tank] {
        &self.tanks
    }

    /// The ship is split: what is at blocks that are `gone` goes along with them, and is returned.
    pub fn split(&mut self, gone: impl Fn([i32; 3]) -> bool) -> Self {
        fn some<T: Copy>(all: &[T], keep: impl Fn(&T) -> bool) -> Vec<T> {
            all.iter().copied().filter(|t| keep(t)).collect()
        }
        let share = |parts: &Parts, went: bool| {
            let at = |p: &[f64; 3]| gone(p.map(|v| v.floor() as i32)) == went;
            Parts {
                engines: some(&parts.engines, |e| at(&e.point)),
                jets: some(&parts.jets, |j| at(&j.point)),
                surfaces: some(&parts.surfaces, |s| at(&s.point)),
                chutes: some(&parts.chutes, |c| at(&c.point)),
                legs: some(&parts.legs, |l| at(&l.point)),
            }
        };
        let (went, stayed) = self.tanks.iter().copied().partition(|t: &Tank| gone(t.pos));
        let mut other = Self {
            air: self.air,
            parts: self.parts.clone(),
            tanks: went,
            open: self.open.clone(),
            feet: self.feet.clone(),
            burnt: f64::INFINITY,
            heat: self.heat.clone(),
            ..Self::default()
        };
        other.heat.reshape();
        other.fit(&share(&self.parts, true));
        self.tanks = stayed;
        self.fit(&share(&self.parts, false));
        other
    }

    /// The ship is made of other blocks now.
    pub fn reshape(&mut self) {
        self.panels = None;
        self.push = None;
        self.burnt = f64::INFINITY;
        self.heat.reshape();
    }

    /// True if engines burn, so that the ship can't rest.
    pub fn is_driven(&self) -> bool {
        self.parts
            .engines
            .iter()
            .any(|e| e.power > 0.0 && (e.tanks == ENDLESS || self.has(e.tanks)))
    }

    /// True if there is anything that a pilot can steer with.
    pub fn steers(&self) -> bool {
        !self.parts.jets.is_empty()
            || self.parts.engines.iter().any(|e| e.swivel > 0.0)
            || self.parts.surfaces.iter().any(|s| s.turns > 0.0)
    }

    fn has(&self, tanks: u32) -> bool {
        [Propellant::Fuel, Propellant::Oxidizer]
            .iter()
            .all(|&holds| {
                self.tanks
                    .iter()
                    .any(|t| t.tanks == tanks && t.holds == holds && t.amount > 0.0)
            })
    }

    /// Takes what engines burn in `dt` seconds out of their tanks. They burn less hard, or not at all, if there isn't
    /// enough.
    pub fn burn(&mut self, dt: f64) {
        struct Wanted {
            tanks: u32,
            most: f64,
            share: f64,
        }
        let mut wanted: Vec<Wanted> = Vec::new();
        let engines = self
            .parts
            .engines
            .iter()
            .map(|e| (e.tanks, e.power * e.flow * dt));
        for (tanks, kg) in engines.chain(self.jetted.drain(..)) {
            if tanks == ENDLESS || kg <= 0.0 {
                continue;
            }
            match wanted.iter_mut().find(|w| w.tanks == tanks) {
                Some(w) => w.most += kg,
                None => wanted.push(Wanted {
                    tanks,
                    most: kg,
                    share: 1.0,
                }),
            }
        }
        for w in &mut wanted {
            let sum = |holds: Propellant| {
                let of = self.tanks.iter();
                of.filter(|t| t.tanks == w.tanks && t.holds == holds)
                    .map(|t| t.amount)
                    .sum::<f64>()
            };
            let (fuel, oxidizer) = (sum(Propellant::Fuel), sum(Propellant::Oxidizer));
            let (of_fuel, of_oxidizer) = (w.most * (1.0 - OXIDIZER_SHARE), w.most * OXIDIZER_SHARE);
            w.share = (fuel / of_fuel).min(oxidizer / of_oxidizer).min(1.0);
            for t in self.tanks.iter_mut().filter(|t| t.tanks == w.tanks) {
                let (used, all) = match t.holds {
                    Propellant::Fuel => (of_fuel * w.share, fuel),
                    Propellant::Oxidizer => (of_oxidizer * w.share, oxidizer),
                };
                if all > 0.0 {
                    t.amount = (t.amount * (1.0 - used / all)).max(0.0);
                }
            }
            self.burnt += w.most * w.share;
        }
        self.burning = self
            .parts
            .engines
            .iter()
            .map(|e| {
                let share = wanted.iter().find(|w| w.tanks == e.tanks);
                e.power * share.map_or(1.0, |w| w.share)
            })
            .collect();
    }

    /// The ship's mass, `dry` being that without what is in its tanks: `None` while it is still about what it was when
    /// this was last asked, with `mass` kg.
    pub fn weigh(&mut self, dry: &MassProperties, mass: f64) -> Option<MassProperties> {
        if self.burnt < mass * 1e-4 {
            return None;
        }
        self.burnt = 0.0;
        let half = Vector::splat(0.5);
        let load: MassProperties = self
            .tanks
            .iter()
            .filter(|t| t.amount > 0.0)
            .map(|t| {
                let at = Vector::new(
                    f64::from(t.pos[0]),
                    f64::from(t.pos[1]),
                    f64::from(t.pos[2]),
                );
                MassProperties::from_cuboid(t.amount, half)
                    .transform_by(&Pose::from_translation(at + half))
            })
            .sum();
        Some(*dry + load)
    }

    /// Whether the air does anything to a ship that moves at `flow` through it.
    fn in_air(&self, flow: Vector) -> Option<Air> {
        let speed = flow.length();
        self.air
            .filter(|air| speed > CALM && air.density / 2.0 * speed * speed > FAINT)
    }

    /// What acts on a ship of `mass` in one step, which is turned by `rotation`, moves at `velocity` in the world and
    /// turns at `spin` in its own frame. `fixed` is a force and a torque that act on it anyway, also in its frame, and
    /// `hull` finds its skin.
    #[allow(clippy::too_many_arguments)]
    pub fn step(
        &mut self,
        mass: &ShipMass,
        rotation: Rotation,
        velocity: Vector,
        spin: Vector,
        fixed: (Vector, Vector),
        orders: Orders,
        hull: impl FnOnce() -> Arc<Hull>,
        dt: f64,
    ) -> Flown {
        let middle = vector(mass.center);
        let wind = self.air.map_or(Vector::ZERO, |air| vector(air.wind));
        let flow = rotation.inverse() * (velocity - wind);
        let air = self.in_air(flow);
        let mut drag = air.map(|air| {
            let panels = self
                .panels
                .get_or_insert_with(|| hull().skins.iter().map(Panel::of).collect());
            let near =
                |a: Vector, b: Vector, least: f64| (a - b).length() <= STALE * b.length() + least;
            let last = self.push.as_ref().filter(|p| {
                near(flow, p.flow, 0.05)
                    && near(spin, p.spin, 0.02)
                    && near(middle, p.middle, 0.05)
                    && (p.density / air.density - 1.0).abs() <= STALE
            });
            if let Some(push) = last {
                return push.drag;
            }
            let drag = air::resistance(panels, air.density, flow, spin, middle);
            self.push = Some(Push {
                flow,
                spin,
                middle,
                density: air.density,
                drag,
            });
            drag
        });

        let flaps: Vec<Flap> = air.map_or(Vec::new(), |air| {
            let surfaces = self.parts.surfaces.iter();
            surfaces
                .filter_map(|s| {
                    let arm = vector(s.point) - middle;
                    let flow = flow + spin.cross(arm);
                    let speed = flow.length();
                    (speed > CALM).then(|| Flap {
                        arm,
                        normal: vector(s.normal),
                        flow,
                        k: air.density / 2.0 * speed * s.area,
                        turns: s.turns,
                    })
                })
                .collect()
        });
        let thin = self.air.map_or(0.0, |air| air.pressure / SEA_PRESSURE);
        let engines: Vec<Running> = self
            .parts
            .engines
            .iter()
            .zip(&self.burning)
            .filter(|(_, burning)| **burning > 0.0)
            .filter_map(|(e, burning)| {
                let push = vector(e.push);
                let most = push.length();
                let left = (1.0 - (1.0 - e.dense) * thin).max(0.0);
                (most * left > 0.0).then(|| Running {
                    arm: vector(e.point) - middle,
                    way: push / most,
                    push: most * left * burning,
                    swivel: e.swivel,
                })
            })
            .collect();

        let (mut force, mut torque) = fixed;
        for e in &engines {
            force += e.way * e.push;
            torque += e.arm.cross(e.way * e.push);
        }
        let tells = self.tells;
        let mut did = std::mem::take(&mut self.did);
        if tells {
            did.extend(engines.iter().map(|e| (e.arm + middle, e.way * e.push)));
        }
        let mut tell = |flap: &Flap, normal: Vector| {
            if tells {
                let mut own = Six::ZERO;
                let pull = flap.resist(normal, &mut own);
                let slow = halves(own.times(six(flow, spin))).0;
                did.push((flap.arm + middle, pull - slow));
            }
        };
        let mut any = !engines.is_empty();

        let steering = orders.steering;
        let steers = steering.assist || steering.is_commanded();
        let pushed = vector(steering.push);
        if !steers && pushed == Vector::ZERO {
            *orders.held = None;
            for flap in &flaps {
                let pull = flap.resist(flap.normal, drag.as_mut().expect("there is air"));
                force += pull;
                torque += flap.arm.cross(pull);
                tell(flap, flap.normal);
            }
            self.did = did;
            return Flown {
                force,
                torque,
                drag,
                any,
            };
        }

        // What there is to steer with.
        let axes = [Vector::X, Vector::Y, Vector::Z];
        let about = |f: &dyn Fn(Vector) -> f64| Vector::new(f(axes[0]), f(axes[1]), f(axes[2]));
        let jets: Vec<_> = self
            .parts
            .jets
            .iter()
            .filter(|j| j.push > 0.0 && (j.tanks == ENDLESS || self.has(j.tanks)))
            .map(|j| (vector(j.point) - middle, *j))
            .collect();
        let mut able = Able {
            wheels: steering.torque,
            ..Able::default()
        };
        for e in engines.iter().filter(|e| e.swivel > 0.0) {
            able.moves += about(&|axis| {
                let lean = e.lean(axis);
                e.arm.cross(lean * e.push).dot(axis).max(0.0)
            });
        }
        for flap in flaps.iter().filter(|f| f.turns > 0.0) {
            let grip = flap.grip();
            let whole = grip.length();
            if whole > 0.0 {
                able.moves += about(&|axis| flap.turns * grip.dot(axis).powi(2) / whole);
            }
        }
        for (arm, jet) in &jets {
            let reach = arm.length();
            if reach > 1e-6 {
                able.jets += about(&|axis| jet.push * axis.cross(*arm).length_squared() / reach);
            }
        }
        let known = {
            let mut known = torque;
            if let Some(skin) = &drag {
                let mut whole = *skin;
                for flap in &flaps {
                    let pull = flap.resist(flap.normal, &mut whole);
                    known += flap.arm.cross(pull);
                }
                known -= halves(whole.times(six(flow, spin))).1;
            }
            known
        };
        let free = able.moves + Vector::splat(able.wheels);
        // An axis that something can hardly turn the ship about is as good as none.
        let least = steering::times(&mass.inertia, Vector::ONE).abs() * 1e-4;
        let worth = |a: f64, least: f64| if a > least { a } else { 0.0 };
        let all = free + able.jets;
        let all = Vector::new(
            worth(all.x, least.x),
            worth(all.y, least.y),
            worth(all.z, least.z),
        );
        let turning = Turning {
            rotation,
            spin,
            known,
        };
        let wanted = if steers {
            steering::wanted(steering, orders.aim, orders.held, mass, &turning, all)
        } else {
            Vector::ZERO
        };
        let share = |w: f64, a: f64| {
            if a > 0.0 {
                (w / a).clamp(-1.0, 1.0)
            } else {
                0.0
            }
        };
        let shares = Vector::new(
            share(wanted.x, free.x),
            share(wanted.y, free.y),
            share(wanted.z, free.z),
        );

        // First what costs nothing: engines lean and surfaces turn, and wheels do what that leaves.
        let mut given = Vector::ZERO;
        let mut leaned = Vector::ZERO;
        if shares != Vector::ZERO {
            for e in engines.iter().filter(|e| e.swivel > 0.0) {
                let push = ((e.way + e.lean(shares)).normalize() - e.way) * e.push;
                force += push;
                leaned += e.arm.cross(push);
            }
            given += leaned;
        }
        for flap in &flaps {
            let drag = drag.as_mut().expect("there is air");
            let grip = flap.grip();
            let whole = grip.length();
            let angle = if flap.turns > 0.0 && whole > 0.0 {
                flap.turns * (shares.dot(grip) / whole).clamp(-1.0, 1.0)
            } else {
                0.0
            };
            let normal = flap.turned(angle);
            if angle != 0.0 {
                let pushed = |normal: Vector| {
                    let mut own = Six::ZERO;
                    let pull = flap.resist(normal, &mut own);
                    flap.arm.cross(pull) - halves(own.times(six(flow, spin))).1
                };
                given += pushed(normal) - pushed(flap.normal);
            }
            let pull = flap.resist(normal, drag);
            force += pull;
            torque += flap.arm.cross(pull);
            tell(flap, normal);
        }
        self.did = did;
        let limit = |v: Vector, most: f64| v.clamp(Vector::splat(-most), Vector::splat(most));
        let wheels = limit(wanted - given, able.wheels);
        torque += leaned + wheels; // what surfaces give is in `drag`
        any |= wheels != Vector::ZERO;

        // Then gas jets, and only for what is still missing.
        let missing = wanted - given - wheels;
        let missing = Vector::new(
            share(missing.x, able.jets.x),
            share(missing.y, able.jets.y),
            share(missing.z, able.jets.z),
        );
        if missing.length() > 1e-3 || pushed != Vector::ZERO {
            for (arm, jet) in &jets {
                let reach = arm.length().max(1e-6);
                let way = pushed + missing.cross(*arm) / reach;
                let way = way / way.length().max(1.0);
                force += way * jet.push;
                torque += arm.cross(way * jet.push);
                self.jetted.push((jet.tanks, jet.flow * way.length() * dt));
                any = true;
            }
        }
        Flown {
            force,
            torque,
            drag,
            any,
        }
    }

    /// Adds what parachutes do to the ship at `pose`; true if there are any out.
    pub fn hang(&mut self, pose: &Pose, moving: &Moving, dt: f64, effect: &mut Effect) -> bool {
        let Some(air) = self.air.filter(|_| !self.parts.chutes.is_empty()) else {
            return false;
        };
        for (chute, open) in self.parts.chutes.iter().zip(&mut self.open) {
            let arm = pose.transform_point(vector(chute.point)) - moving.center;
            let flow = moving.velocity + moving.spin.cross(arm) - vector(air.wind);
            let speed = flow.length();
            let press = air.density / 2.0 * speed * speed;
            if press > FILLS {
                *open = (*open + dt / OPENING).min(1.0);
            }
            if speed < CALM {
                continue;
            }
            // In a fast wind it opens only as far as its lines hold.
            let pull = (press * chute.area * *open * *open).min(chute.most);
            let slow = pull / speed;
            if self.tells {
                let at = vector(chute.point);
                self.did
                    .push((at, pose.rotation.inverse() * (flow * -slow)));
            }
            effect.drag.point(arm, slow);
            effect.push(arm, vector(air.wind) * slow);
        }
        true
    }

    /// Adds what the ship's legs do, `mass` being all of it. `ground` finds what is below a place in the world, looking
    /// one way, so far. True if any stands.
    pub fn stand(
        &mut self,
        pose: &Pose,
        moving: &Moving,
        mass: &ShipMass,
        ground: impl Fn(Vector, Vector, f64) -> Option<Found>,
        dt: f64,
        effect: &mut Effect,
    ) -> bool {
        struct Touch {
            leg: usize,
            foot: Vector,
            up: Vector,
            /// How far it is pressed in.
            in_: f64,
        }
        let mut touching = Vec::new();
        for (i, leg) in self.parts.legs.iter().enumerate() {
            let from = pose.transform_point(vector(leg.point));
            let way = pose.rotation * vector(leg.way);
            match ground(from, way, leg.length) {
                Some((far, up)) if up.dot(way) < -0.2 => touching.push(Touch {
                    leg: i,
                    foot: from + way * far,
                    up,
                    in_: leg.length - far,
                }),
                _ => self.feet[i] = None,
            }
        }
        let turn = pose.rotation;
        // Each leg is as strong as it takes to carry its share.
        let load = mass.mass / self.parts.legs.len().max(1) as f64;
        for t in &touching {
            let leg = &self.parts.legs[t.leg];
            let arm = t.foot - moving.center;
            let mut stiff = load * GRAVITY / (REST * leg.stroke);
            let mut spring = stiff * t.in_;
            if t.in_ > leg.stroke {
                spring += BOTTOM * stiff * (t.in_ - leg.stroke);
                stiff *= BOTTOM;
            }
            let spring = spring.min(leg.most);
            let speed = moving.velocity + moving.spin.cross(arm);
            let sinking = -speed.dot(t.up);
            // What the spring gains in this step counts as damping, so that it can't swing however stiff it is.
            let mut damp = DAMPING * (stiff * load).sqrt() + dt * stiff;
            if sinking < 0.0 {
                damp = damp.min(spring / -sinking);
            } else if sinking > 0.0 {
                damp = damp.min((leg.most - spring) / sinking);
            }
            effect.push(arm, t.up * spring);
            effect.drag.along(t.up, arm, damp);

            let held = (spring + damp * sinking).max(0.0);
            if self.tells {
                let at = vector(leg.point);
                self.did.push((at, turn.inverse() * (t.up * held)));
            }
            let grip = GRIP * held;
            let slide = speed + t.up * sinking;
            let rolls = turn * vector(leg.rolls);
            let rolls = rolls - t.up * rolls.dot(t.up);
            let wheel = (rolls.length() > 0.1).then(|| rolls.normalize());
            let free = wheel.filter(|_| leg.brake < 1.0);
            // It stands where it first touched, and is pulled back there, until that takes more than its grip.
            let stood = *self.feet[t.leg].get_or_insert(t.foot);
            let mut off = t.foot - stood;
            off -= t.up * off.dot(t.up);
            let mut across = slide;
            if let Some(way) = free {
                off -= way * off.dot(way);
                across -= way * slide.dot(way);
                let along = slide.dot(way).abs();
                let most = (ROLLING + leg.brake * (GRIP - ROLLING)) * held;
                effect
                    .drag
                    .along(way, arm, (most / along.max(1e-3)).min(2.0 * load * HOLD));
            }
            let pull = load * HOLD * HOLD;
            let slow = DAMPING * load * HOLD + dt * pull;
            if (off * pull + across * slow).length() <= grip {
                effect.push(arm, -off * pull);
                hold(&mut effect.drag, t.up, free, arm, slow);
                self.feet[t.leg] = Some(t.foot - off);
            } else {
                // It slides, held back by just its grip.
                let fast = across.length().max(1e-3);
                hold(&mut effect.drag, t.up, free, arm, (grip / fast).min(slow));
                let back = if across.length() > 1e-3 {
                    across / fast
                } else {
                    off.normalize_or_zero()
                };
                self.feet[t.leg] = Some(t.foot - back * (grip / pull * 0.5));
            }
        }
        !touching.is_empty()
    }

    /// How far the ship's legs reach out of it, at most.
    pub fn reach(&self) -> f64 {
        self.parts.legs.iter().fold(0.0, |r, l| l.length.max(r))
    }
}

/// Adds `k` against every motion along the ground, whose way up is `up`; for a wheel only across the way it is `free` to
/// roll.
fn hold(drag: &mut Six, up: Vector, free: Option<Vector>, arm: Vector, k: f64) {
    match free {
        Some(way) => drag.along(up.cross(way), arm, k),
        None => {
            let aside = if up.x.abs() < 0.7 {
                Vector::X
            } else {
                Vector::Y
            };
            let a = up.cross(aside).normalize();
            drag.along(a, arm, k);
            drag.along(up.cross(a), arm, k);
        }
    }
}
