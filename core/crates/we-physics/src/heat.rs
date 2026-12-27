//! What the air a ship stops does to its skin (M5d): it gets hot, glows, and what can't stand that burns away, as long
//! as the air is that hot.
//!
//! Each patch of the ship's [`Skin`](crate::hull::Skin) has one temperature. The air that flows past it gives it heat,
//! the more the denser it is and the more squarely the patch meets it, and it loses heat by glowing. Orbits around
//! planets as small as these are slow, so the air counts a ship's speed [`TIMES`] over: coming home is as hot as it is
//! on Earth.

use crate::air::Air;
use crate::hull::{Hull, Skin};
use rapier3d_f64::prelude::Vector;
use std::collections::{HashMap, HashSet};
use std::sync::Arc;

/// How many times over the speed of a ship counts when it heats air. Low orbits are 28 times as fast around Earth.
const TIMES: f64 = 8.5;
/// Twice the heat that warms a kilogram of air by a kelvin, in J/(kg·K).
const TWICE_AIR: f64 = 2010.0;
/// Which share of the heat of the air that a patch meets squarely gets into it.
const TAKES: f64 = 0.002;
/// What of that a patch gets that the air slides along, and one that is turned away.
const ALONG: f64 = 0.1;
const BEHIND: f64 = 0.03;
/// What still air takes from warm skin, and water, in W/(m²·K).
const STILL_AIR: f64 = 8.0;
const WATER: f64 = 5_000.0;
/// What it takes to warm a square metre of skin by a kelvin, in J.
const SKIN: f64 = 20_000.0;
/// How well skin glows, times the Stefan-Boltzmann constant.
const GLOWS: f64 = 0.8 * 5.670_374e-8;
/// Skin that is not this much warmer than what is around it, in kelvin, is not worth telling.
const COLD: f64 = 100.0;
/// The temperature of a ship that has long been at rest, in kelvin, in the sun of space, too, and that of water.
const MILD: f64 = 288.0;
/// Air only matters if it gets this much warmer where the ship stops it, in kelvin.
const WARM: f64 = 60.0;
/// Seconds in which skin wears through that is twice as hot as it stands.
const WEARS: f64 = 0.5;
/// How much sooner or later than others of its kind a block wears through, as a share: a wall goes bit by bit.
const UNEVEN: f64 = 0.4;

/// How warm air gets that a ship stops which moves through it at `speed`, in kelvin.
pub fn stopped(air: &Air, speed: f64) -> f64 {
    let speed = TIMES * speed;
    air.temperature + speed * speed / TWICE_AIR
}

/// How hot a ship's skin is.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct SkinHeat {
    /// The hottest patch, in kelvin.
    pub hottest: f64,
    /// How close the worst patch is to its limit: 1 where skin begins to burn away. That takes air as hot as that, too.
    pub strain: f64,
    /// How warm the air is that the ship stops, in kelvin; 0 where there is none.
    pub air: f64,
}

/// The skin of a ship before it was rebuilt.
#[derive(Clone)]
struct Before {
    hull: Arc<Hull>,
    warm: Vec<f64>,
    /// Which blocks had burnt through.
    burnt: HashSet<[i32; 3]>,
}

/// The skin of a ship while it is any warmer or colder than usual.
#[derive(Clone, Default)]
pub(crate) struct Heat {
    /// What `warm` is about, patch by patch. A ship that was rebuilt has none until its new hull is asked for.
    hull: Option<Arc<Hull>>,
    warm: Vec<f64>,
    old: Option<Before>,
    /// How far blocks have worn through, 0 to 1.
    worn: HashMap<[i32; 3], f64>,
    burnt: Vec<[i32; 3]>,
    now: Option<SkinHeat>,
}

impl Heat {
    /// How hot it is; `None` while there is nothing to tell.
    pub fn now(&self) -> Option<SkinHeat> {
        self.now
    }

    /// How many blocks have burnt through and weren't taken yet.
    pub fn burnt(&self) -> usize {
        self.burnt.len()
    }

    /// Up to `most` blocks that have burnt through, each once.
    pub fn take_burnt(&mut self, most: usize) -> Vec<[i32; 3]> {
        self.burnt.drain(..most.min(self.burnt.len())).collect()
    }

    /// The ship is made of other blocks now.
    pub fn reshape(&mut self) {
        if let Some(hull) = self.hull.take() {
            let gone = self.worn.iter().filter(|(_, worn)| **worn >= 1.0);
            self.old = Some(Before {
                hull,
                warm: std::mem::take(&mut self.warm),
                burnt: gone.map(|(cell, _)| *cell).collect(),
            });
        }
        // What is still there, or there again, wears anew.
        self.worn.retain(|_, worn| *worn < 1.0);
    }

    /// Heats and cools the ship's skin for `dt` seconds. It moves at `flow` through the `air`, in its own frame, and
    /// `wet` says if it is in the water. `hull` finds its skin.
    pub fn step(
        &mut self,
        air: Option<&Air>,
        flow: Vector,
        wet: bool,
        hull: impl FnOnce() -> Arc<Hull>,
        dt: f64,
    ) {
        let speed = flow.length();
        let stopped = air.map_or(0.0, |air| stopped(air, speed));
        let mild = air.map_or(MILD, |air| air.temperature);
        let hot = air.is_some_and(|air| stopped > air.temperature + WARM && air.density > 1e-9);
        if !hot && self.now.is_none() {
            return;
        }
        if self.hull.is_none() {
            let hull = hull();
            self.warm = match self.old.take() {
                Some(before) => carried(&hull, &before),
                None => vec![MILD; hull.skins.len()],
            };
            let faces = &hull.faces;
            self.worn
                .retain(|cell, _| faces.iter().any(|f| f.cell == *cell));
            self.hull = Some(hull);
        }
        let hull = self.hull.clone().expect("made above");
        let along = if speed > 0.0 {
            flow / speed
        } else {
            Vector::ZERO
        };
        // Per kelvin between the air that is stopped and a patch that meets it squarely, in W/m².
        let flux = air.map_or(0.0, |air| {
            TAKES * air.density * TIMES * speed * TWICE_AIR / 2.0
        });
        let mut now = SkinHeat {
            hottest: 0.0,
            strain: 0.0,
            air: stopped,
        };
        let mut settled = !hot;
        for (skin, warm) in hull.skins.iter().zip(&mut self.warm) {
            let takes = flux * meets(skin, along);
            // Linearised, so that no step is too long however dense the air is.
            let (other, at) = if wet {
                (WATER, MILD)
            } else {
                (air.map_or(0.0, |_| STILL_AIR), mild)
            };
            let glow = GLOWS * warm.powi(3);
            let sky = GLOWS * mild.powi(4);
            let gain = takes * (stopped - *warm) + other * (at - *warm) - glow * *warm + sky;
            *warm += gain / (SKIN / dt + takes + other + 4.0 * glow);
            now.hottest = now.hottest.max(*warm);
            now.strain = now.strain.max(warm.min(stopped) / skin.limit);
            settled &= *warm < mild.max(MILD) + COLD;
        }
        if now.strain > 1.0 {
            self.wear(&hull, stopped, dt);
        }
        if settled {
            *self = Self {
                burnt: std::mem::take(&mut self.burnt),
                ..Self::default()
            };
        } else {
            self.now = Some(now);
        }
    }

    /// Wears away what is hotter than it stands, if the ship stops air that is, too: `stopped`, in kelvin. A ship that
    /// has landed is still hot, but it doesn't burn on.
    fn wear(&mut self, hull: &Hull, stopped: f64, dt: f64) {
        for face in &hull.faces {
            let skin = &hull.skins[face.skin as usize];
            let warm = self.warm[face.skin as usize].min(stopped);
            if warm <= skin.limit || warm <= face.limit || !face.front {
                continue;
            }
            let worn = self.worn.entry(face.cell).or_insert(0.0);
            if *worn < 1.0 {
                *worn += dt / WEARS * (warm / face.limit - 1.0).min(1.0) * uneven(face.cell);
                if *worn >= 1.0 {
                    self.burnt.push(face.cell);
                }
            }
        }
    }
}

/// How much of the heat of air that comes `along` a patch gets, if it is 1 where that meets the patch squarely.
fn meets(skin: &Skin, along: Vector) -> f64 {
    let v = |a: [f64; 3]| Vector::new(a[0], a[1], a[2]);
    let smooth = v(skin.normal).dot(along);
    // The blunt side of a step in a slope counts as the slope does, the side of a tower as a side.
    let mut out = [0.0; 3];
    out[skin.side as usize / 2] = if skin.side % 2 == 1 { 1.0 } else { -1.0 };
    let straight = v(out).dot(along);
    let facing = smooth.min(straight);
    if facing > 0.0 {
        ALONG + (1.0 - ALONG) * facing * skin.open
    } else if straight > -0.3 {
        ALONG
    } else {
        BEHIND
    }
}

/// How fast a block wears compared with others, by where it is.
fn uneven(cell: [i32; 3]) -> f64 {
    let mut h = 0x9E37_79B9_7F4A_7C15_u64;
    for v in cell {
        h = (h ^ u64::from(v as u32)).wrapping_mul(0xFF51_AFD7_ED55_8CCD);
        h ^= h >> 33;
    }
    1.0 + UNEVEN * ((h >> 40) as f64 / (1u64 << 23) as f64 - 1.0)
}

/// How warm each patch of `hull` is, which was another one `before`. What lay under burnt skin is as warm as that, and
/// what was laid bare in any other way is cool.
fn carried(hull: &Hull, before: &Before) -> Vec<f64> {
    let Before {
        hull: old,
        warm,
        burnt,
    } = before;
    let had: HashMap<(u8, [i32; 3]), f64> = old
        .faces
        .iter()
        .map(|f| {
            let skin = f.skin as usize;
            ((old.skins[skin].side, f.cell), warm[skin])
        })
        .collect();
    let mut sums = vec![(0.0, 0u32); hull.skins.len()];
    for f in &hull.faces {
        let side = hull.skins[f.skin as usize].side;
        let mut out = f.cell;
        out[side as usize / 2] += if side % 2 == 1 { 1 } else { -1 };
        let under = || had.get(&(side, out)).filter(|_| burnt.contains(&out));
        let at = had.get(&(side, f.cell)).or_else(under);
        let sum = &mut sums[f.skin as usize];
        sum.0 += at.copied().unwrap_or(MILD);
        sum.1 += 1;
    }
    sums.iter().map(|(sum, n)| sum / f64::from(*n)).collect()
}
