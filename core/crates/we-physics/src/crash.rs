//! What knocks do to a ship (M5e): which blocks they crush, which joints they tear, and how what is left goes on.
//!
//! The solver stops a ship that hits something within a step or two, whatever that takes. What it really takes is worked
//! out afterwards. A ship gives way a little, so a knock pushes back as hard as it takes to use up its energy over that
//! way, but never harder than the blocks that touch can bear before they are crushed. If crushing them uses up less than
//! there is, the ship goes on through them. And a piece whose joint tears goes on, too, all but for what the joint took.

use crate::blocks::{ShipBlock, ShipMass};
use crate::parts::Tank;
use crate::strength::{self, Cut, Frame, Load, Lump};
use crate::world::STEP_SECONDS;
use rapier3d_f64::math::{Rotation, Vector};
use std::collections::HashMap;

/// So far a ship gives way to a knock before anything breaks, in metres.
const GIVES: f64 = 0.2;
/// Of what a block's face holds, this much crushes it.
const CRUSHES: f64 = 0.1;
/// Slower knocks crush nothing, in m/s.
const HARMLESS: f64 = 6.0;
/// Layers of blocks that are crushed at once, at most. What is left of a knock comes again.
const DEEP: usize = 4;
/// What pushes steadily is what has done so for about this long, in seconds.
const STEADY: f64 = 0.25;
/// A knock slower than this is none, in m/s.
const CALM: f64 = 0.5;
/// The joints of a ship that was just rebuilt are looked at after so many steps, unless something knocks it.
const LATER: u32 = 20;
/// A knock is hard enough to look at them anyway if it pushes this much on each kilogram, in N.
const HARD: f64 = 20.0;
/// How far from the places the solver pushes at a block touches, too, in metres.
const AROUND: f64 = 0.75;
/// Blocks touch if they are within this of the lowest, in metres.
const EVEN: f64 = 0.25;
/// Spinning slower than this pulls at nothing, in rad/s.
const SLOW: f64 = 0.5;
/// What broke is kept for so many steps until it is taken, and then until the ship is made anew.
const UNTAKEN: u32 = 60;
const UNMADE: u32 = 30;
/// A piece with this share of what touches is what was knocked.
const KNOCKED: f64 = 0.25;
/// Once walls give in, the next ones do so many steps later: the water that comes in takes some of the load off.
const FLOODS: u32 = 45;
/// How many steps someone aboard feels as one jolt.
const FELT: usize = 3;

/// What broke of a ship.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Damage {
    /// Blocks that are no more.
    pub crushed: Vec<[i32; 3]>,
    /// Blocks and which of their sides tore off: −x, +x, −y, +y, −z, +z.
    pub torn: Vec<([i32; 3], u8)>,
    /// How fast it hit something, in m/s; 0 if it broke for another reason.
    pub speed: f64,
}

/// How a body moves in the world: its middle, and its spin.
#[derive(Clone, Copy, Debug, Default)]
pub(crate) struct Twist {
    pub velocity: Vector,
    pub spin: Vector,
}

impl Twist {
    pub fn at(&self, arm: Vector) -> Vector {
        self.velocity + self.spin.cross(arm)
    }
}

/// Where the solver pushed a ship off something, in the ship's frame.
#[derive(Clone, Debug)]
pub(crate) struct Touch {
    /// The way it pushed.
    pub normal: Vector,
    /// Places, and how hard it pushed there, in N·s.
    pub points: Vec<(Vector, f64)>,
    /// How fast they closed in on each other before the step, and after it, in m/s.
    pub closing: [f64; 2],
}

impl Touch {
    fn impulse(&self) -> f64 {
        self.points.iter().map(|p| p.1).sum()
    }

    /// What stopping took, in joules.
    fn energy(&self) -> f64 {
        (self.impulse() * (self.closing[0] + self.closing[1]) / 2.0).max(0.0)
    }
}

/// A ship during the step it has just done.
pub(crate) struct Moved<'a> {
    pub mass: &'a ShipMass,
    pub rotation: Rotation,
    pub before: Twist,
    pub after: Twist,
    /// How much faster it fell, in m/s.
    pub fallen: Vector,
    pub tanks: &'a [Tank],
}

/// What a knock left behind, until the ship is made anew without it.
#[derive(Clone)]
struct Wreck {
    damage: Damage,
    age: u32,
    taken: bool,
    remade: bool,
    /// How the ship moved before the knock, with its middle at `center`; `None` if it broke for another reason.
    calm: Option<Twist>,
    center: Vector,
    /// How much of what it has lost of that each piece gets back, by its number; most of the ship is piece 0.
    keeps: Vec<f64>,
    piece: HashMap<[i32; 3], u8>,
}

/// How a ship stands knocks, and all else that pulls at it.
pub(crate) struct Toughness {
    lumps: Vec<Lump>,
    breaks: bool,
    /// Worked out when it is first needed; the inner one is missing for a lattice.
    frame: Option<Option<Frame>>,
    age: u32,
    /// What its parts did in the last step: where, and how hard.
    pub loads: Vec<(Vector, Vector)>,
    /// What touches it steadily, in newtons.
    steady: f64,
    /// What the last few steps' knocks took to stop, in joules.
    knock: f64,
    knocked: u32,
    /// How it moved before that, and what jolt there was by then.
    calm: Twist,
    calm_jolt: f64,
    recent: [Vector; FELT],
    jolt: f64,
    strain: f64,
    told: (f64, f64),
    /// So many steps go by before more walls give in.
    flooding: u32,
    /// The fastest of the last few steps' knocks, in m/s.
    fast: f64,
    wreck: Option<Wreck>,
}

/// The part of a plane between a few places.
struct Patch {
    corners: Vec<[f64; 2]>,
}

impl Patch {
    fn around(mut corners: Vec<[f64; 2]>) -> Self {
        let n = corners.len() as f64;
        let mid = [0, 1].map(|k| corners.iter().map(|c| c[k]).sum::<f64>() / n);
        let angle = |c: &[f64; 2]| (c[1] - mid[1]).atan2(c[0] - mid[0]);
        corners.sort_by(|a, b| angle(a).total_cmp(&angle(b)));
        Self { corners }
    }

    fn is_near(&self, p: [f64; 2], within: f64) -> bool {
        let n = self.corners.len();
        let mut inside = n > 2;
        for i in 0..n {
            let (a, b) = (self.corners[i], self.corners[(i + 1) % n]);
            let (way, to) = ([b[0] - a[0], b[1] - a[1]], [p[0] - a[0], p[1] - a[1]]);
            let length = way[0] * way[0] + way[1] * way[1];
            let along = if length > 0.0 {
                ((to[0] * way[0] + to[1] * way[1]) / length).clamp(0.0, 1.0)
            } else {
                0.0
            };
            let off = [to[0] - way[0] * along, to[1] - way[1] * along];
            if off[0] * off[0] + off[1] * off[1] <= within * within {
                return true;
            }
            inside &= way[0] * to[1] - way[1] * to[0] >= 0.0;
        }
        inside
    }
}

/// A block over the place that touches: how far up, and where in the plane.
struct Over {
    block: u32,
    height: f64,
    at: [f64; 2],
}

impl Toughness {
    pub fn new(blocks: &[ShipBlock]) -> Self {
        let breaks = blocks.iter().any(|b| b.strength.is_finite());
        Self {
            lumps: if breaks {
                strength::lumps(blocks)
            } else {
                Vec::new()
            },
            breaks,
            frame: None,
            age: 0,
            loads: Vec::new(),
            steady: 0.0,
            knock: 0.0,
            knocked: 0,
            calm: Twist::default(),
            calm_jolt: 0.0,
            recent: [Vector::ZERO; FELT],
            jolt: 0.0,
            strain: 0.0,
            told: (0.0, 0.0),
            flooding: 0,
            fast: 0.0,
            wreck: None,
        }
    }

    /// The same for the part of the ship that is made of `blocks`, and has so much of its mass.
    pub fn part(&self, blocks: &[ShipBlock], share: f64) -> Self {
        Self {
            steady: self.steady * share.min(1.0),
            calm: self.calm,
            calm_jolt: self.calm_jolt,
            recent: self.recent,
            jolt: self.jolt,
            strain: 0.0,
            told: self.told,
            flooding: self.flooding,
            wreck: self.wreck.clone().map(|wreck| Wreck {
                remade: wreck.taken,
                ..wreck
            }),
            ..Self::new(blocks)
        }
    }

    pub fn breaks(&self) -> bool {
        self.breaks
    }

    pub fn lumps(&self) -> &[Lump] {
        &self.lumps
    }

    /// True while something broke that the ship still has.
    pub fn is_wrecked(&self) -> bool {
        self.wreck.is_some()
    }

    /// How many blocks and joints broke that weren't taken yet.
    pub fn damaged(&self) -> usize {
        match &self.wreck {
            Some(wreck) if !wreck.taken => wreck.damage.crushed.len() + wreck.damage.torn.len(),
            _ => 0,
        }
    }

    pub fn take(&mut self) -> Option<Damage> {
        let wreck = self.wreck.as_mut().filter(|w| !w.taken)?;
        wreck.taken = true;
        wreck.age = 0;
        Some(wreck.damage.clone())
    }

    /// Tells from now on of what happened since this was last called.
    pub fn measure(&mut self) {
        self.told = (self.strain, self.jolt);
        self.strain = 0.0;
        self.jolt = 0.0;
        self.calm_jolt = 0.0;
    }

    /// What is asked of the weakest place, as a share of what it holds, but for knocks.
    pub fn strain(&self) -> f64 {
        self.told.0
    }

    /// The hardest jolt someone aboard felt, in m/s.
    pub fn jolt(&self) -> f64 {
        self.told.1
    }

    /// What a ship that was made anew after a knock gets back of its speed, if it hasn't yet. It moves as `now` says, is
    /// turned by `rotation`, and has its middle at `center`.
    pub fn go_on(&mut self, now: Twist, rotation: Rotation, center: Vector) -> Option<Twist> {
        let wreck = self.wreck.as_mut()?;
        wreck.age += 1;
        let late = wreck.age > if wreck.taken { UNMADE } else { UNTAKEN };
        if !wreck.remade && !late {
            return None;
        }
        let wreck = self.wreck.take()?;
        let calm = wreck.calm?;
        let lost = calm.at(rotation * (center - wreck.center)) - now.velocity;
        let keep = if wreck.remade {
            let piece = self.lumps.first().and_then(|l| wreck.piece.get(&l.pos));
            wreck.keeps[piece.map_or(0, |&p| p as usize)]
        } else {
            0.0
        };
        self.jolt = self.jolt.max((1.0 - keep) * lost.length());
        self.recent = [Vector::ZERO; FELT];
        (keep > 0.0).then(|| Twist {
            velocity: lost * keep,
            spin: (calm.spin - now.spin) * keep,
        })
    }

    /// The step went by without anything that could break the ship.
    pub fn rest(&mut self, after: Twist) {
        self.loads.clear();
        self.knock = 0.0;
        self.knocked = 0;
        self.calm = after;
    }

    /// Finds what the step did to the ship. `solid` says if there is something of the world at a place in the ship's
    /// frame.
    pub fn check(&mut self, moved: &Moved, touches: &[Touch], solid: impl Fn(Vector) -> bool) {
        let mass = moved.mass.mass;
        self.recent.rotate_right(1);
        self.recent[0] = moved.after.velocity - moved.before.velocity - moved.fallen;
        let felt: Vector = self.recent.iter().copied().sum();
        let energy: f64 = touches.iter().map(Touch::energy).sum();
        if energy < 0.5 * mass * CALM * CALM {
            self.jolt = self.jolt.max(felt.length());
            self.calm = moved.after;
            self.calm_jolt = self.jolt;
            self.knocked = 0;
        } else {
            if self.knocked == 0 || self.knocked > 6 {
                self.calm = moved.before;
                self.knocked = 0;
                self.fast = 0.0;
            }
            self.knocked += 1;
            self.jolt = self.jolt.max(felt.length());
        }
        self.knock = self.knock / 2.0 + energy;
        for touch in touches {
            self.fast = self.fast.max(touch.closing[0]);
        }
        let push = touches.iter().map(Touch::impulse).sum::<f64>() / STEP_SECONDS;
        let steady = self.steady;
        self.steady += (push - steady) * (STEP_SECONDS / STEADY).min(1.0);
        if !self.breaks {
            self.loads.clear();
            return;
        }
        self.age += 1;
        let hard = self.knock / GIVES > HARD * mass;
        let spin = moved.rotation.inverse() * moved.after.spin;
        if touches.is_empty() && self.loads.is_empty() && spin.length() < SLOW
            || self.frame.is_none() && self.age < LATER && !hard
        {
            self.loads.clear();
            return;
        }
        let frame = self.frame.get_or_insert_with(|| Frame::new(&self.lumps));
        let Some(frame) = frame else {
            self.loads.clear();
            return;
        };
        let lumps = &self.lumps;
        let mut loads: Vec<Load> = self
            .loads
            .drain(..)
            .filter_map(|(at, force)| {
                Some(Load {
                    block: frame.block_at(lumps, at)?,
                    at,
                    force,
                    touch: false,
                })
            })
            .collect();
        let mut crushed: Vec<u32> = Vec::new();
        let mut left = 0.0;
        for touch in touches {
            let impulse = touch.impulse();
            if impulse <= 0.0 {
                continue;
            }
            let over = over(lumps, touch);
            let touching = pressed(lumps, touch, &over, &solid);
            let bears: f64 = touching
                .iter()
                .map(|&(i, _)| CRUSHES * lumps[i as usize].holds)
                .sum();
            // Of what the last steps took, this has the share that it has of this one.
            let share = touch.energy() / energy.max(f64::MIN_POSITIVE) * self.knock;
            let force = (impulse / STEP_SECONDS).min(steady * impulse / STEP_SECONDS / push)
                + (share / GIVES).min(bears);
            loads.extend(touching.iter().map(|&(block, part)| Load {
                block,
                at: lumps[block as usize].center() - touch.normal * 0.5,
                force: touch.normal * (force * part),
                touch: true,
            }));
            if self.fast > HARMLESS {
                left += crush(lumps, &over, share, &mut crushed);
            }
        }
        let tanks: Vec<(u32, Vector, f64)> = moved
            .tanks
            .iter()
            .filter(|t| t.amount > 0.0)
            .filter_map(|t| {
                let at = Vector::new(
                    f64::from(t.pos[0]) + 0.5,
                    f64::from(t.pos[1]) + 0.5,
                    f64::from(t.pos[2]) + 0.5,
                );
                Some((frame.block_at(lumps, at)?, at, t.amount))
            })
            .collect();
        let (strain, cuts) = frame.strain(lumps, moved.mass, spin, &loads, &tanks);
        if self.knock < 0.5 * mass * CALM * CALM {
            self.strain = self.strain.max(strain);
        }
        if crushed.is_empty() && cuts.is_empty() {
            return;
        }
        let through = if crushed.is_empty() {
            0.0
        } else {
            (left / self.knock).clamp(0.0, 1.0).sqrt()
        };
        let hit = self.knocked > 0;
        let (keeps, piece) = pieces(lumps, &loads, &cuts, through);
        self.wreck = Some(Wreck {
            damage: Damage {
                crushed: crushed.iter().map(|&i| lumps[i as usize].pos).collect(),
                torn: cuts.into_iter().flat_map(|cut| cut.faces).collect(),
                speed: if hit { self.fast } else { 0.0 },
            },
            age: 0,
            taken: false,
            remade: false,
            calm: hit.then_some(self.calm),
            center: Vector::from_array(moved.mass.center),
            keeps,
            piece,
        });
        if hit {
            self.jolt = self.calm_jolt; // it comes once it is known how the pieces go on
        }
        self.knock = 0.0;
        self.knocked = 0;
        self.recent = [Vector::ZERO; FELT];
    }

    /// Water asked so much of the ship's walls, and broke in through these.
    pub fn pressed(&mut self, strain: f64, walls: Vec<[i32; 3]>) {
        self.strain = self.strain.max(strain);
        self.flooding = self.flooding.saturating_sub(1);
        if walls.is_empty() || self.flooding > 0 {
            return;
        }
        self.flooding = FLOODS;
        self.wreck = Some(Wreck {
            damage: Damage {
                crushed: walls,
                ..Damage::default()
            },
            age: 0,
            taken: false,
            remade: false,
            calm: None,
            center: Vector::ZERO,
            keeps: vec![0.0],
            piece: HashMap::new(),
        });
    }
}

/// The blocks that `touch` is under, up to so far as it could crush them.
fn over(lumps: &[Lump], touch: &Touch) -> Vec<Over> {
    let n = touch.normal;
    let aside = if n.x.abs() < 0.7 {
        Vector::X
    } else {
        Vector::Y
    };
    let a = n.cross(aside).normalize();
    let b = n.cross(a);
    let flat = |p: Vector| [p.dot(a), p.dot(b)];
    let patch = Patch::around(touch.points.iter().map(|&(p, _)| flat(p)).collect());
    let level = touch.points.iter().map(|(p, _)| p.dot(n)).sum::<f64>() / touch.points.len() as f64;
    let half = (n.x.abs() + n.y.abs() + n.z.abs()) / 2.0;
    let mut over: Vec<Over> = lumps
        .iter()
        .enumerate()
        .filter_map(|(i, lump)| {
            let middle = lump.center();
            let height = middle.dot(n) - half - level;
            let near = height > -1.0 && height < DEEP as f64 + 1.0;
            let at = flat(middle);
            (near && patch.is_near(at, AROUND)).then_some(Over {
                block: i as u32,
                height,
                at,
            })
        })
        .collect();
    let lowest = over.iter().map(|o| o.height).fold(f64::INFINITY, f64::min);
    for o in &mut over {
        o.height -= lowest;
    }
    over
}

/// The blocks that touch, and how much of the push each gets.
fn pressed(
    lumps: &[Lump],
    touch: &Touch,
    over: &[Over],
    solid: &impl Fn(Vector) -> bool,
) -> Vec<(u32, f64)> {
    let n = touch.normal;
    let half = (n.x.abs() + n.y.abs() + n.z.abs()) / 2.0;
    let mut touching: Vec<&Over> = over.iter().filter(|o| o.height < EVEN).collect();
    let held: Vec<&Over> = touching
        .iter()
        .copied()
        .filter(|o| solid(lumps[o.block as usize].center() - n * (half + 0.4)))
        .collect();
    if !held.is_empty() {
        touching = held;
    }
    if touching.is_empty() {
        return Vec::new();
    }
    // As much in all as the solver pushed, and about the same middle: pressed harder the further one goes that way.
    let count = touching.len() as f64;
    let mid = [0, 1].map(|k| touching.iter().map(|o| o.at[k]).sum::<f64>() / count);
    let [mut uu, mut vv, mut uv] = [count / 12.0, count / 12.0, 0.0];
    for o in &touching {
        let (u, v) = (o.at[0] - mid[0], o.at[1] - mid[1]);
        uu += u * u;
        vv += v * v;
        uv += u * v;
    }
    let aside = if n.x.abs() < 0.7 {
        Vector::X
    } else {
        Vector::Y
    };
    let a = n.cross(aside).normalize();
    let b = n.cross(a);
    let impulse = touch.impulse();
    let push = touch.points.iter().map(|&(p, i)| p * i).sum::<Vector>() / impulse;
    let off = [push.dot(a) - mid[0], push.dot(b) - mid[1]];
    let whole = uu * vv - uv * uv;
    let tilt = [
        (vv * off[0] - uv * off[1]) / whole,
        (uu * off[1] - uv * off[0]) / whole,
    ];
    let mut parts: Vec<(u32, f64)> = touching
        .iter()
        .map(|o| {
            let more = tilt[0] * (o.at[0] - mid[0]) + tilt[1] * (o.at[1] - mid[1]);
            (o.block, (1.0 / count + more).max(0.0))
        })
        .collect();
    let sum: f64 = parts.iter().map(|p| p.1).sum();
    for p in &mut parts {
        p.1 /= sum;
    }
    parts
}

/// Crushes layer by layer what `energy` is enough for, and returns what is left of it.
fn crush(lumps: &[Lump], over: &[Over], energy: f64, crushed: &mut Vec<u32>) -> f64 {
    let mut left = energy;
    for layer in 0..DEEP {
        let here = || {
            over.iter()
                .filter(move |o| (o.height + EVEN).floor() as usize == layer)
        };
        let takes: f64 = here()
            .map(|o| CRUSHES * lumps[o.block as usize].holds)
            .sum();
        if takes <= 0.0 || left < takes / 2.0 {
            break;
        }
        left = (left - takes).max(0.0);
        for o in here() {
            if !crushed.contains(&o.block) {
                crushed.push(o.block);
            }
        }
    }
    left
}

/// How much of its speed each piece gets back that `cuts` leave, and which piece the blocks are in that came off. What
/// was knocked gets `through` of it.
fn pieces(
    lumps: &[Lump],
    loads: &[Load],
    cuts: &[Cut],
    through: f64,
) -> (Vec<f64>, HashMap<[i32; 3], u8>) {
    let mut of = vec![0u8; if cuts.is_empty() { 0 } else { lumps.len() }];
    let mut piece = HashMap::new();
    for (i, cut) in cuts.iter().enumerate() {
        for &block in &cut.off {
            of[block as usize] = i as u8 + 1;
            piece.insert(lumps[block as usize].pos, i as u8 + 1);
        }
    }
    let mut pushed = vec![0.0; cuts.len() + 1];
    for load in loads.iter().filter(|l| l.touch) {
        pushed[of.get(load.block as usize).map_or(0, |&p| p as usize)] += load.force.length();
    }
    let all: f64 = pushed.iter().sum();
    let hardest = cuts.iter().map(|c| c.strain).fold(1.0, f64::max);
    let keeps = pushed
        .iter()
        .enumerate()
        .map(|(i, &push)| {
            if cuts.is_empty() || push > KNOCKED * all {
                return through;
            }
            let strain = if i == 0 { hardest } else { cuts[i - 1].strain };
            through.max(1.0 - 1.0 / strain)
        })
        .collect();
    (keeps, piece)
}
