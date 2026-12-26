//! A world where what breaks comes apart as the game has it.
#![allow(dead_code)]

use std::collections::{BTreeMap, HashMap, HashSet, VecDeque};
use we_physics::{Damage, SECTION_WORDS, SectionPos, ShipBlock, ShipMotion, World};

pub type Blocks = BTreeMap<[i32; 3], ShipBlock>;

/// Pieces of fewer blocks than this are gone.
const CRUMBS: usize = 4;

pub struct Lab {
    pub world: World,
    pub ships: BTreeMap<u32, Blocks>,
    pub damage: Vec<(u32, Damage)>,
    /// The hardest jolt aboard each ship so far.
    pub jolts: BTreeMap<u32, f64>,
    pub strain: f64,
    pub crumbs: usize,
}

pub fn block(pos: [i32; 3], mass: f64, strength: f64) -> ShipBlock {
    ShipBlock {
        strength: strength * 1e6,
        ..ShipBlock::full(pos, mass)
    }
}

pub fn blocks(list: impl IntoIterator<Item = ShipBlock>) -> Blocks {
    list.into_iter().map(|b| (b.pos, b)).collect()
}

/// All of a box, corners included.
pub fn all(min: [i32; 3], max: [i32; 3]) -> impl Iterator<Item = [i32; 3]> {
    let [x, y, z] = [0, 1, 2].map(|i| min[i]..=max[i]);
    x.flat_map(move |x| {
        let z = z.clone();
        y.clone()
            .flat_map(move |y| z.clone().map(move |z| [x, y, z]))
    })
}

impl Lab {
    /// With ground up to y = 0 for so many sections around.
    pub fn new(around: i32) -> Self {
        let mut world = World::new();
        for x in -around..around {
            for z in -around..around {
                let pos = SectionPos { x, y: -1, z };
                world
                    .set_section(pos, &[u64::MAX; SECTION_WORDS], &[])
                    .unwrap();
            }
        }
        Self {
            world,
            ships: BTreeMap::new(),
            damage: Vec::new(),
            jolts: BTreeMap::new(),
            strain: 0.0,
            crumbs: 0,
        }
    }

    pub fn add(&mut self, id: u32, motion: &ShipMotion, ship: Blocks) {
        let list: Vec<_> = ship.values().cloned().collect();
        self.world.add_ship(id, motion, &list).unwrap();
        self.ships.insert(id, ship);
    }

    /// So many of the game's ticks: three steps each, and what broke comes apart in the tick after.
    pub fn tick(&mut self, count: u32) {
        for _ in 0..count {
            let broken: Vec<u32> = self
                .world
                .ships()
                .iter()
                .filter(|s| s.damaged > 0)
                .map(|s| s.id)
                .collect();
            self.world.step(3).unwrap();
            self.world.measure_weights();
            for s in self.world.ships() {
                let jolt = self.jolts.entry(s.id).or_insert(0.0);
                *jolt = jolt.max(s.jolt);
                self.strain = self.strain.max(s.strain);
            }
            for id in broken {
                let damage = self.world.take_ship_damage(id).unwrap().unwrap();
                self.come_apart(id, &damage);
                self.damage.push((id, damage));
            }
        }
    }

    fn come_apart(&mut self, id: u32, damage: &Damage) {
        let ship = self.ships.get_mut(&id).unwrap();
        for cell in &damage.crushed {
            ship.remove(cell);
        }
        let mut torn: HashSet<([i32; 3], usize)> = HashSet::new();
        for &(cell, side) in &damage.torn {
            torn.insert((cell, side as usize));
            torn.insert((next(cell, side as usize), side as usize ^ 1));
        }
        let mut pieces = parts(ship, &torn);
        pieces.sort_by_key(|p| std::cmp::Reverse(p.len()));
        self.crumbs += pieces
            .iter()
            .filter(|p| p.len() < CRUMBS)
            .map(Blocks::len)
            .sum::<usize>();
        pieces.retain(|p| p.len() >= CRUMBS);
        if pieces.is_empty() {
            self.ships.remove(&id);
            self.world.remove_ship(id).unwrap();
            return;
        }
        let mut left: Blocks = pieces
            .iter()
            .flatten()
            .map(|(k, v)| (*k, v.clone()))
            .collect();
        for piece in &pieces[1..] {
            let new = self.ships.keys().max().unwrap() + 1;
            left.retain(|cell, _| !piece.contains_key(cell));
            let list = |b: &Blocks| b.values().cloned().collect::<Vec<_>>();
            self.world
                .split_ship(id, new, &list(&left), &list(piece))
                .unwrap();
            self.ships.insert(new, piece.clone());
            let jolt = self.jolts[&id];
            self.jolts.insert(new, jolt);
        }
        if pieces.len() == 1 {
            let list: Vec<_> = left.values().cloned().collect();
            self.world.rebuild_ship(id, &list).unwrap();
        }
        self.ships.insert(id, pieces.swap_remove(0));
    }

    pub fn count(&self) -> usize {
        self.ships.values().map(Blocks::len).sum()
    }
}

fn next(mut cell: [i32; 3], side: usize) -> [i32; 3] {
    cell[side / 2] += if side % 2 == 1 { 1 } else { -1 };
    cell
}

fn parts(ship: &Blocks, torn: &HashSet<([i32; 3], usize)>) -> Vec<Blocks> {
    let mut left: HashMap<[i32; 3], &ShipBlock> = ship.iter().map(|(k, v)| (*k, v)).collect();
    let mut found = Vec::new();
    for start in ship.keys() {
        let Some(first) = left.remove(start) else {
            continue;
        };
        let mut part = Blocks::from([(*start, first.clone())]);
        let mut open = VecDeque::from([*start]);
        while let Some(cell) = open.pop_front() {
            for side in 0..6 {
                let beside = next(cell, side);
                if !torn.contains(&(cell, side))
                    && let Some(b) = left.remove(&beside)
                {
                    part.insert(beside, b.clone());
                    open.push_back(beside);
                }
            }
        }
        found.push(part);
    }
    found
}
