use crate::atmosphere::Atmosphere;
use crate::clock::Clock;
use crate::flight::next_crossing;
use crate::planet::{Planet, Reference};
use glam::{DQuat, DVec3};
use std::collections::{BTreeMap, BTreeSet};
use std::fmt;
use we_orbit::{BodyId, Conic, propagate};
use we_physics::{Aim, PhysicsError, STEP_SECONDS, ShipBlock, ShipMotion, World};

/// Where the bodies of ships in orbit wait in the physics world: far above everything, each with room to turn.
pub const BERTH_HEIGHT: f64 = 1.0e7;
/// Blocks from one berth to the next.
const BERTH_ROOM: f64 = 2_048.0;
/// How far ahead the path of a coasting ship is searched for crossings, in seconds.
const LOOK_AHEAD: f64 = 20_000.0;
/// The same for one whose engines run.
const GLANCE: f64 = 1.0;
/// Changes of speed smaller than this in a step, in m/s, are rounding.
const NOTHING: f64 = 1e-9;
/// A day clock that is this many seconds off from what was foreseen has been set.
const SET: f64 = 1e-3;
/// Greatest time warp.
pub const MAX_WARP: f64 = 1_000.0;
/// Below this altitude in metres a ship is on its way back to the ground, and time should run normally. Where there is
/// air, that begins at its top.
pub const LOW: f64 = 1_500.0;
/// Slower than this, in m/s, a ship has no direction that it moves in, and keeps the attitude it has. Whatever bobs in
/// the sea or slides down a slope is slower, and would only ever tumble after itself.
const DRIFTING: f64 = 3.0;

/// Where a ship's centre of mass is and how it moves about `body`, along axes that don't turn. Metres and m/s.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Orbit {
    pub body: BodyId,
    pub place: [f64; 3],
    pub velocity: [f64; 3],
}

/// A ship in orbit, now.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Orbiting {
    pub orbit: Orbit,
    /// The unit quaternion (x, y, z, w) that turns the ship's frame into axes that don't turn.
    pub rotation: [f64; 4],
    /// Radians per second about those axes. During time warp what it will go on with.
    pub spin: [f64; 3],
    /// Grows whenever the ship leaves the path it was coasting on.
    pub changes: u32,
    /// Seconds until it gets below [`LOW`] if it coasts, infinite if it won't, and 0 while that isn't known yet.
    pub until_low: f64,
}

/// A direction that a ship can hold.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Heading {
    /// The way it moves: over the ground, through the air, or in orbit.
    Prograde,
    /// Back along it.
    Retrograde,
    /// Square to its orbit, northwards if that goes eastwards, or the other way.
    Normal,
    Antinormal,
    /// Away from what it orbits, square to the way it moves, or towards it.
    Outwards,
    Inwards,
    /// Straight up.
    Up,
    /// A unit vector along axes that don't turn.
    Fixed([f64; 3]),
}

/// Why a ship couldn't change its frame.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum OrbitError {
    Physics(PhysicsError),
    /// It is in orbit already, or isn't.
    WrongFrame(u32),
    /// There is no planet where it is, or the body it orbits has no surface.
    NoPlanet(u32),
}

impl From<PhysicsError> for OrbitError {
    fn from(error: PhysicsError) -> Self {
        Self::Physics(error)
    }
}

impl fmt::Display for OrbitError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Physics(error) => error.fmt(f),
            Self::WrongFrame(id) => write!(f, "ship {id} is not in that frame"),
            Self::NoPlanet(id) => write!(f, "there is no planet's surface at ship {id}"),
        }
    }
}

impl std::error::Error for OrbitError {}

/// A ship in orbit, as it was at `epoch` (the ships' clock). It has been coasting since.
struct Orbiter {
    body: BodyId,
    place: DVec3,
    velocity: DVec3,
    epoch: f64,
    changes: u32,
    /// `None` if it is out of date.
    ahead: Option<Ahead>,
}

/// What a coasting ship has ahead of it, by the ships' clock.
#[derive(Clone, Copy)]
struct Ahead {
    /// When it gets into which sphere of influence.
    crossing: Option<(f64, BodyId)>,
    /// Until when that has been looked at.
    until: f64,
    /// When it gets below [`LOW`], also if that is after the crossing.
    low: f64,
}

/// Planets, their ground and water, and ships on them and in orbit.
pub struct Sim {
    reference: Reference,
    world: World,
    clock: Clock,
    orbiters: BTreeMap<u32, Orbiter>,
    /// Ships that fall as the planet under them has it, rather than with a gravity set by hand.
    over_planets: BTreeSet<u32>,
    /// What is to point where on ships that hold a direction: a unit vector in the ship's frame.
    headings: BTreeMap<u32, ([f64; 3], Heading)>,
    warping: bool,
}

impl Default for Sim {
    fn default() -> Self {
        Self::new()
    }
}

fn vec(v: [f64; 3]) -> DVec3 {
    DVec3::from_array(v)
}

fn finite(v: &[f64]) -> bool {
    v.iter().all(|x| x.is_finite())
}

/// Where ship `id`'s centre of mass waits.
fn berth(id: u32) -> DVec3 {
    let (row, column) = (id >> 12, id & 0xFFF);
    DVec3::new(f64::from(column), 0.0, f64::from(row)) * BERTH_ROOM + DVec3::Y * BERTH_HEIGHT
}

fn aim(nose: [f64; 3], way: DVec3) -> Aim {
    Aim {
        nose,
        way: way.to_array(),
    }
}

/// Where `heading` is for something that moves at `velocity` where `up` is up, if there is such a direction. `fixed`
/// puts vectors along axes that don't turn in the frame of those.
fn point(
    heading: Heading,
    velocity: DVec3,
    up: DVec3,
    fixed: impl Fn(DVec3) -> DVec3,
) -> Option<DVec3> {
    let along = || (velocity.length() > DRIFTING).then(|| velocity.normalize());
    let normal = || along().and_then(|v| up.cross(v).try_normalize());
    let outwards = || along().map(|v| v.cross(up.cross(v)).normalize_or(up));
    match heading {
        Heading::Prograde => along(),
        Heading::Retrograde => along().map(|v| -v),
        Heading::Normal => normal(),
        Heading::Antinormal => normal().map(|v| -v),
        Heading::Outwards => outwards(),
        Heading::Inwards => outwards().map(|v| -v),
        Heading::Up => Some(up),
        Heading::Fixed(way) => fixed(vec(way)).try_normalize(),
    }
}

impl Sim {
    pub fn new() -> Self {
        Self::with(Reference::new())
    }

    /// Ships among these planets.
    pub fn with(reference: Reference) -> Self {
        Self {
            reference,
            world: World::new(),
            clock: Clock::START,
            orbiters: BTreeMap::new(),
            over_planets: BTreeSet::new(),
            headings: BTreeMap::new(),
            warping: false,
        }
    }

    /// The physics world: the ground, the water, and all ships' bodies. Ships in orbit are there too, at their berths.
    /// What moves, removes or rebuilds ships goes through [`Sim`] instead.
    pub fn world(&self) -> &World {
        &self.world
    }

    pub fn world_mut(&mut self) -> &mut World {
        &mut self.world
    }

    pub fn reference(&self) -> &Reference {
        &self.reference
    }

    pub fn clock(&self) -> Clock {
        self.clock
    }

    /// Sets the clocks. Ships in orbit stay where they are now, and what they have ahead of them is worked out again if
    /// the planets aren't where they would have been.
    pub fn set_clock(&mut self, clock: Clock) -> Result<(), PhysicsError> {
        if !finite(&[clock.ships, clock.planets, clock.pace]) {
            return Err(PhysicsError::Invalid("the clocks must be finite"));
        }
        let old = self.clock;
        if clock.ships != old.ships
            || clock.pace != old.pace
            || (clock.planets - old.planets).abs() > SET
        {
            let mut orbiters = std::mem::take(&mut self.orbiters);
            for orbiter in orbiters.values_mut() {
                (orbiter.place, orbiter.velocity) = self.at(orbiter, old.ships);
                orbiter.epoch = clock.ships;
                orbiter.ahead = None;
            }
            self.orbiters = orbiters;
        }
        self.clock = clock;
        Ok(())
    }

    /// Sets the planets' clock alone, and how fast it runs.
    pub fn set_planets(&mut self, planets: f64, pace: f64) -> Result<(), PhysicsError> {
        self.set_clock(Clock {
            ships: self.clock.ships,
            planets,
            pace,
        })
    }

    /// Whether ship `id` falls as the planet under it has it (see [`crate::Planet::fall`]).
    pub fn set_over_planet(&mut self, id: u32, over: bool) -> Result<(), PhysicsError> {
        if self.world.ship(id).is_none() {
            return Err(PhysicsError::UnknownShip(id));
        }
        if over {
            self.over_planets.insert(id);
        } else if self.over_planets.remove(&id) && !self.orbiters.contains_key(&id) {
            self.world
                .set_ship_fall(id, we_physics::STANDARD_GRAVITY, [0.0; 3])?;
            self.world.set_ship_air(id, None)?;
        }
        Ok(())
    }

    /// Has ship `id` hold its `nose`, a unit vector in its frame, in a direction, until this is set again.
    pub fn set_heading(
        &mut self,
        id: u32,
        heading: Option<([f64; 3], Heading)>,
    ) -> Result<(), PhysicsError> {
        let unit = |v: [f64; 3]| (vec(v).length() - 1.0).abs() < 1e-3;
        let fine = heading.is_none_or(|(nose, heading)| {
            unit(nose) && !matches!(heading, Heading::Fixed(way) if !unit(way))
        });
        if !fine {
            return Err(PhysicsError::Invalid("a heading takes unit vectors"));
        }
        if self.world.ship(id).is_none() {
            return Err(PhysicsError::UnknownShip(id));
        }
        match heading {
            Some(heading) => {
                if self.headings.insert(id, heading) != Some(heading) {
                    self.world.wake_ship(id)?;
                }
            }
            None => {
                self.headings.remove(&id);
                self.world.set_ship_aim(id, None)?;
            }
        }
        Ok(())
    }

    /// As [`World::remove_ship`].
    pub fn remove_ship(&mut self, id: u32) -> Result<(), PhysicsError> {
        self.world.remove_ship(id)?;
        self.orbiters.remove(&id);
        self.over_planets.remove(&id);
        self.headings.remove(&id);
        Ok(())
    }

    /// As [`World::split_ship`], in whichever frame the ship is.
    pub fn split_ship(
        &mut self,
        id: u32,
        new: u32,
        kept: &[ShipBlock],
        gone: &[ShipBlock],
    ) -> Result<(), PhysicsError> {
        self.world.split_ship(id, new, kept, gone)?;
        if self.over_planets.contains(&id) {
            self.over_planets.insert(new);
        }
        if let Some(orbiter) = self.orbiters.get(&id) {
            let (place, velocity) = self.at(orbiter, self.clock.ships);
            let orbiter = Orbiter {
                body: orbiter.body,
                place,
                velocity,
                epoch: self.clock.ships,
                changes: 0,
                ahead: None,
            };
            self.orbiters.insert(new, orbiter);
            // Both bodies are at the old one's berth now.
            self.gather_from(new, berth(id))?;
            self.gather(id)?;
        }
        Ok(())
    }

    /// As [`World::push_ship`], in whichever frame the ship is.
    pub fn push_ship(
        &mut self,
        id: u32,
        impulse: [f64; 3],
        at: [f64; 3],
    ) -> Result<(), PhysicsError> {
        self.world.push_ship(id, impulse, at)?;
        if self.orbiters.contains_key(&id) {
            self.gather(id)?;
        }
        Ok(())
    }

    /// As [`World::rebuild_ship`].
    pub fn rebuild_ship(&mut self, id: u32, blocks: &[ShipBlock]) -> Result<(), PhysicsError> {
        self.world.rebuild_ship(id, blocks)?;
        if self.orbiters.contains_key(&id) {
            // Its centre of mass is another point of it now.
            self.gather(id)?;
        }
        Ok(())
    }

    /// As [`World::set_ship_motion`]: puts ship `id` somewhere in the surface frame. One in orbit leaves it for there.
    pub fn set_ship_motion(&mut self, id: u32, motion: &ShipMotion) -> Result<(), PhysicsError> {
        self.world.set_ship_motion(id, motion)?;
        if self.orbiters.remove(&id).is_some() {
            self.world.forget_weight(id)?;
            self.world.set_ship_stopped(id, false)?;
            if self.over_planets.contains(&id) {
                self.fall(id)?;
            } else {
                self.world
                    .set_ship_fall(id, we_physics::STANDARD_GRAVITY, [0.0; 3])?;
            }
        }
        Ok(())
    }

    // ------------------------------------------------------------------------------------------------ the handoff

    /// Ship `id` goes from the surface frame into orbit about the planet under it, as it is and as it moves.
    pub fn enter_orbit(&mut self, id: u32) -> Result<(), OrbitError> {
        if self.orbiters.contains_key(&id) {
            return Err(OrbitError::WrongFrame(id));
        }
        let state = self.world.ship(id).ok_or(PhysicsError::UnknownShip(id))?;
        let center = vec(self.world.ship_center(id).expect("it is there"));
        let (planet, p) = self
            .reference
            .planet_at(center)
            .ok_or(OrbitError::NoPlanet(id))?;
        let (place, velocity) = planet.to_space(p, vec(state.motion.linvel), self.clock);
        let turn = planet.attitude(p, self.clock);
        let orbit = Orbit {
            body: planet.body,
            place: place.to_array(),
            velocity: velocity.to_array(),
        };
        let rotation = (turn * DQuat::from_array(state.motion.rotation)).normalize();
        let spin = turn * vec(state.motion.angvel);
        self.put_in_orbit(id, &orbit, rotation.to_array(), spin.to_array())
    }

    /// Ship `id` comes back from orbit into the surface frame of the planet it is at.
    pub fn leave_orbit(&mut self, id: u32) -> Result<(), OrbitError> {
        let now = self.orbiting(id).ok_or(OrbitError::WrongFrame(id))?;
        let (planet, (p, velocity)) = self
            .reference
            .planet_of(now.orbit.body)
            .and_then(|planet| {
                let to =
                    planet.to_ground(vec(now.orbit.place), vec(now.orbit.velocity), self.clock)?;
                Some((planet, to))
            })
            .ok_or(OrbitError::NoPlanet(id))?;
        let turn = planet.attitude(p, self.clock).inverse();
        let rotation = (turn * DQuat::from_array(now.rotation)).normalize();
        let center = vec(self.world.ship_mass(id).expect("it is there").center);
        let motion = ShipMotion {
            position: (planet.level(p) - rotation * center).to_array(),
            rotation: rotation.to_array(),
            linvel: velocity.to_array(),
            angvel: (turn * vec(now.spin)).to_array(),
        };
        self.world.set_ship_stopped(id, false)?;
        self.world.set_ship_motion(id, &motion)?;
        self.world.forget_weight(id)?;
        self.orbiters.remove(&id);
        self.over_planets.insert(id);
        self.fall(id)?;
        Ok(())
    }

    /// Puts ship `id`, in whichever frame it is, on `orbit`.
    pub fn put_in_orbit(
        &mut self,
        id: u32,
        orbit: &Orbit,
        rotation: [f64; 4],
        spin: [f64; 3],
    ) -> Result<(), OrbitError> {
        if !(finite(&orbit.place) && finite(&orbit.velocity))
            || vec(orbit.place).length() < 1.0
            || self.reference.system.body(orbit.body).is_none()
        {
            return Err(PhysicsError::Invalid(
                "an orbit needs a body of the system, a place away from its centre, and a velocity",
            )
            .into());
        }
        // Checks the rotation and the spin, and that there is such a ship.
        self.moor(id, rotation, spin)?;
        self.world.set_ship_fall(id, 0.0, [0.0; 3])?;
        self.world.set_ship_stopped(id, self.warping)?;
        let changes = self.orbiters.get(&id).map_or(0, |o| o.changes + 1);
        self.orbiters.insert(
            id,
            Orbiter {
                body: orbit.body,
                place: vec(orbit.place),
                velocity: vec(orbit.velocity),
                epoch: self.clock.ships,
                changes,
                ahead: None,
            },
        );
        Ok(())
    }

    /// Puts ship `id`'s body into its berth, without speed.
    fn moor(&mut self, id: u32, rotation: [f64; 4], spin: [f64; 3]) -> Result<(), PhysicsError> {
        let mass = self
            .world
            .ship_mass(id)
            .ok_or(PhysicsError::UnknownShip(id))?;
        let position = berth(id) - DQuat::from_array(rotation) * vec(mass.center);
        let motion = ShipMotion {
            position: position.to_array(),
            rotation,
            linvel: [0.0; 3],
            angvel: spin,
        };
        self.world.set_ship_motion(id, &motion)
    }

    // ------------------------------------------------------------------------------------------------ in orbit

    /// Whether ship `id` is in orbit.
    pub fn is_orbiting(&self, id: u32) -> bool {
        self.orbiters.contains_key(&id)
    }

    /// Ship `id` as it is now, if it is in orbit.
    pub fn orbiting(&self, id: u32) -> Option<Orbiting> {
        let orbiter = self.orbiters.get(&id)?;
        let motion = self.world.ship(id)?.motion;
        let (place, velocity) = self.at(orbiter, self.clock.ships);
        Some(Orbiting {
            orbit: Orbit {
                body: orbiter.body,
                place: place.to_array(),
                velocity: velocity.to_array(),
            },
            rotation: motion.rotation,
            spin: motion.angvel,
            changes: orbiter.changes,
            until_low: orbiter
                .ahead
                .map_or(0.0, |ahead| (ahead.low - self.clock.ships).max(0.0)),
        })
    }

    /// Place and velocity of `orbiter` when the ships' clock says `ships`, if it coasts till then.
    fn at(&self, orbiter: &Orbiter, ships: f64) -> (DVec3, DVec3) {
        let mu = self
            .reference
            .system
            .body(orbiter.body)
            .expect("checked before")
            .mu;
        propagate(mu, orbiter.place, orbiter.velocity, ships - orbiter.epoch)
    }

    /// What ship `id`'s body did in its berth, by its engines or because its centre of mass moved, happens to its orbit.
    fn gather(&mut self, id: u32) -> Result<(), PhysicsError> {
        self.gather_from(id, berth(id))
    }

    /// The same if its body was at `berth`.
    fn gather_from(&mut self, id: u32, berth: DVec3) -> Result<(), PhysicsError> {
        let state = self.world.ship(id).ok_or(PhysicsError::UnknownShip(id))?;
        let gained = vec(state.motion.linvel);
        let center = vec(self.world.ship_center(id).expect("it is there"));
        let moved = center - berth;
        // A ship that only turns stays where it is but for rounding.
        if gained.length() < NOTHING && moved.length() < 1e-6 {
            return Ok(());
        }
        let orbiter = &self.orbiters[&id];
        let (place, velocity) = self.at(orbiter, self.clock.ships);
        let orbiter = self.orbiters.get_mut(&id).expect("just looked at");
        orbiter.place = place + moved;
        orbiter.velocity = velocity + gained;
        orbiter.epoch = self.clock.ships;
        orbiter.changes = orbiter.changes.wrapping_add(1);
        orbiter.ahead = None;
        self.moor(id, state.motion.rotation, state.motion.angvel)
    }

    /// Seconds until something that moves so about `body` gets below [`LOW`], if it coasts.
    fn until_low(&self, body: BodyId, place: DVec3, velocity: DVec3) -> f64 {
        let air = self.reference.planet_of(body).and_then(|p| p.atmosphere);
        let body = self.reference.system.body(body).expect("checked before");
        let low = body.radius + air.map_or(LOW, |air| air.top.max(LOW));
        if place.length() < low {
            return 0.0;
        }
        Conic::of(body.mu, place, velocity)
            .until_radius(low, false)
            .unwrap_or(f64::INFINITY)
    }

    /// Place and velocity about `into` of what is at `place` and moves at `velocity` about `body`, its parent or its
    /// child, when the ships' clock says `at`.
    fn seen_from(
        &self,
        into: BodyId,
        body: BodyId,
        place: DVec3,
        velocity: DVec3,
        at: f64,
    ) -> (DVec3, DVec3) {
        let system = &self.reference.system;
        let inwards = system.body(into).and_then(|b| b.link).map(|l| l.parent) == Some(body);
        let (off, moves) = system
            .state_about_parent(if inwards { into } else { body }, self.clock.planets_at(at))
            .expect("it is a body");
        let moves = moves * self.clock.pace;
        if inwards {
            (place - off, velocity - moves)
        } else {
            (place + off, velocity + moves)
        }
    }

    /// What `orbiter` has ahead of it from `from` on, looking `horizon` seconds far.
    fn look_ahead(&self, orbiter: &Orbiter, from: f64, horizon: f64) -> Ahead {
        let (place, velocity) = self.at(orbiter, from);
        let clock = Clock {
            ships: from,
            planets: self.clock.planets_at(from),
            ..self.clock
        };
        let system = &self.reference.system;
        let (found, looked) = next_crossing(system, clock, orbiter.body, place, velocity, horizon);
        let mut low = self.until_low(orbiter.body, place, velocity);
        if let Some(crossing) = found.filter(|crossing| crossing.after < low) {
            let at = from + crossing.after;
            let (place, velocity) = self.at(orbiter, at);
            let (place, velocity) =
                self.seen_from(crossing.into, orbiter.body, place, velocity, at);
            low = crossing.after + self.until_low(crossing.into, place, velocity);
        }
        Ahead {
            crossing: found.map(|crossing| (from + crossing.after, crossing.into)),
            until: from + looked,
            low: from + low,
        }
    }

    /// Takes ship `id` through the spheres of influence it got into since this was last called.
    fn cross(&mut self, id: u32) {
        let now = self.clock.ships;
        // A ship can't get through more than a few in one call.
        for _ in 0..8 {
            let orbiter = &self.orbiters[&id];
            let ahead = match orbiter.ahead {
                Some(ahead) if ahead.until > now || ahead.crossing.is_some() => ahead,
                last => {
                    // From when it was last looked at, so that nothing in between is missed.
                    let from = last.map_or(orbiter.epoch, |ahead| ahead.until);
                    let busy = last.is_none() && now - from <= 2.0 * STEP_SECONDS;
                    let horizon = if busy {
                        GLANCE
                    } else {
                        LOOK_AHEAD + now - from
                    };
                    self.look_ahead(orbiter, from, horizon)
                }
            };
            if let Some((at, into)) = ahead.crossing.filter(|&(at, _)| at <= now) {
                let (place, velocity) = self.at(orbiter, at);
                let (place, velocity) = self.seen_from(into, orbiter.body, place, velocity, at);
                let orbiter = self.orbiters.get_mut(&id).expect("just looked at");
                *orbiter = Orbiter {
                    body: into,
                    place,
                    velocity,
                    epoch: at,
                    changes: orbiter.changes.wrapping_add(1),
                    ahead: None,
                };
            } else {
                let orbiter = self.orbiters.get_mut(&id).expect("just looked at");
                orbiter.ahead = Some(ahead);
                if ahead.until > now {
                    return;
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ time

    /// Sets how ship `id` falls from where it is over a planet, and how it moves, and the air there: nothing of it where
    /// there is no planet. And where it is to point, if it holds a direction.
    fn fall(&mut self, id: u32) -> Result<(), PhysicsError> {
        let Some(state) = self.world.ship(id) else {
            return Err(PhysicsError::UnknownShip(id));
        };
        if state.sleeping {
            return Ok(());
        }
        let center = vec(self.world.ship_center(id).expect("it is there"));
        let Some((planet, p)) = self.reference.planet_at(center) else {
            self.world.set_ship_air(id, None)?;
            self.world.set_ship_aim(id, None)?;
            return self.world.set_ship_fall(id, 0.0, [0.0; 3]);
        };
        let velocity = vec(state.motion.linvel);
        let (gravity, pull) = planet.fall(p, velocity, self.clock);
        let mut air = planet.atmosphere.and_then(|air| air.at(p.y));
        if let Some(air) = &mut air {
            // Drag goes with the square of the real speed, and slows the ship in the grid's terms.
            air.density *= planet.stretch(p, velocity);
        }
        if let Some(&(nose, heading)) = self.headings.get(&id) {
            let fixed = |way| planet.attitude(p, self.clock).inverse() * way;
            let way = point(heading, velocity, DVec3::Y, fixed);
            self.world.set_ship_aim(id, way.map(|way| aim(nose, way)))?;
        }
        self.world.set_ship_air(id, air)?;
        self.world.set_ship_fall(id, gravity, pull.to_array())
    }

    /// Sets the air around ship `id`, which is in orbit, and where it is to point.
    fn meet_air(&mut self, id: u32) -> Result<(), PhysicsError> {
        let orbiter = &self.orbiters[&id];
        let planet = self.reference.planet_of(orbiter.body);
        let atmosphere = planet.and_then(|planet| Some((planet, planet.atmosphere?)));
        let heading = self.headings.get(&id);
        // Most ships just coast, far above.
        let low = |(planet, air): &(&Planet, Atmosphere)| {
            let nearest = planet.sphere.radius() + air.top;
            orbiter
                .ahead
                .is_none_or(|ahead| ahead.low <= self.clock.ships)
                || orbiter.place.length() < nearest
        };
        let near = atmosphere.filter(low);
        if near.is_none() && heading.is_none() {
            return self.world.set_ship_air(id, None);
        }
        let (place, velocity) = self.at(orbiter, self.clock.ships);
        let mut flow = velocity;
        let mut air = None;
        if let Some((planet, atmosphere)) = near {
            air = atmosphere.at(place.length() - planet.sphere.radius());
            if let Some(air) = &mut air {
                // Its body stands still in its berth, and the air goes by.
                flow = velocity - planet.moves(place, self.clock);
                air.wind = (-flow).to_array();
            }
        }
        let aim = heading.and_then(|&(nose, heading)| {
            let way = point(heading, flow, place.normalize(), |way| way)?;
            Some(aim(nose, way))
        });
        self.world.set_ship_aim(id, aim)?;
        self.world.set_ship_air(id, air)
    }

    /// Advances `steps` steps of [`STEP_SECONDS`]. With `warp` above 1, both clocks and the ships in orbit go on that
    /// many times as fast; those keep their attitudes, whatever their wheels and engines would do.
    pub fn advance(&mut self, steps: u32, warp: f64) -> Result<(), PhysicsError> {
        if steps > we_physics::MAX_STEPS {
            return Err(PhysicsError::Invalid("too many steps in one call"));
        }
        if !(1.0..=MAX_WARP).contains(&warp) {
            return Err(PhysicsError::Invalid("time warp must be 1 to 1,000"));
        }
        let warping = warp > 1.0;
        let ids: Vec<u32> = self.orbiters.keys().copied().collect();
        if warping != self.warping {
            self.warping = warping;
            for &id in &ids {
                self.world.set_ship_stopped(id, warping)?;
            }
        }
        for _ in 0..steps {
            for id in self.over_planets.clone() {
                if !self.orbiters.contains_key(&id) {
                    self.fall(id)?;
                }
            }
            if !warping {
                for &id in &ids {
                    self.meet_air(id)?;
                }
            }
            self.world.step(1)?;
            self.clock = self.clock.after(STEP_SECONDS * warp);
            if !warping {
                for &id in &ids {
                    self.gather(id)?;
                }
            }
        }
        self.world.measure_weights();
        for &id in &ids {
            self.cross(id);
        }
        Ok(())
    }
}
