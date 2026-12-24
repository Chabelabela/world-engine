/// The two clocks, in seconds.
///
/// The planets' is Minecraft's day clock: it turns the planets and moves the moon, and players set, stop and skip it.
/// The ships' counts how long ships have flown.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Clock {
    pub ships: f64,
    pub planets: f64,
    /// How fast the planets' clock runs against the ships': 1 as a rule, 0 while the day stands still.
    pub pace: f64,
}

impl Clock {
    pub const START: Self = Self {
        ships: 0.0,
        planets: 0.0,
        pace: 1.0,
    };

    /// What the planets' clock will say when the ships' says `ships`, if nobody touches it.
    pub fn planets_at(self, ships: f64) -> f64 {
        self.planets + self.pace * (ships - self.ships)
    }

    /// `seconds` of the ships' clock later.
    pub fn after(self, seconds: f64) -> Self {
        Self {
            ships: self.ships + seconds,
            planets: self.planets + self.pace * seconds,
            pace: self.pace,
        }
    }
}
