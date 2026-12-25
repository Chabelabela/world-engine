use we_physics::Air;

/// Earth's standard atmosphere up to 71 km: where each layer begins (metres), how warm it is there (kelvin), how much
/// warmer it gets with each metre, and the pressure there (pascals).
const LAYERS: [(f64, f64, f64, f64); 7] = [
    (0.0, 288.15, -6.5e-3, 101_325.0),
    (11_000.0, 216.65, 0.0, 22_632.06),
    (20_000.0, 216.65, 1.0e-3, 5_474.889),
    (32_000.0, 228.65, 2.8e-3, 868.018_7),
    (47_000.0, 270.65, 0.0, 110.906_3),
    (51_000.0, 270.65, -2.8e-3, 66.938_87),
    (71_000.0, 214.65, -2.0e-3, 3.956_42),
];
/// Standard gravity over the gas constant of air, K/m, and that constant, J/(kg K).
const G_R: f64 = 9.806_65 / 287.052_87;
const R: f64 = 287.052_87;

/// The air around a planet: Earth's, only not as high, and denser.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Atmosphere {
    /// How many of Earth's metres one of this one's is.
    pub squeeze: f64,
    /// How many times as dense as Earth's it is, and its pressure that of Earth's.
    pub times: f64,
    /// Where it ends, in metres above sea level.
    pub top: f64,
}

impl Atmosphere {
    /// The home planet's. It is as thick, against the planet's size, as it looks from orbit (M4c); and as dense as it
    /// takes for ships to come home on parachutes, since they enter it at a thirtieth of Earth's speeds.
    pub const HOME: Self = Self {
        squeeze: 8_434.5 / 298.0,
        times: 3.0,
        top: 2_400.0,
    };

    /// The air at `altitude` metres above sea level, still; `None` above its top.
    pub fn at(&self, altitude: f64) -> Option<Air> {
        if altitude >= self.top {
            return None;
        }
        // Down in caves it is as at the sea: squeezed so, it would soon be twice as dense.
        let h = altitude.max(0.0) * self.squeeze;
        let layer = LAYERS.iter().rev().find(|l| h >= l.0);
        let &(base, warm, lapse, pressure) = layer.expect("the first begins at 0");
        let temperature = warm + lapse * (h - base);
        let share = if lapse == 0.0 {
            (-G_R * (h - base) / warm).exp()
        } else {
            (temperature / warm).powf(-G_R / lapse)
        };
        // It fades out over its last tenth, so that nothing jumps there.
        let fade = ((self.top - altitude) / (0.1 * self.top)).min(1.0);
        let pressure = pressure * share * self.times * fade;
        Some(Air {
            density: pressure / (R * temperature),
            pressure,
            temperature,
            wind: [0.0; 3],
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn it_is_earths_squeezed() {
        // Standard values at 0, 11, 20, 32 and 47 km.
        let earth = Atmosphere {
            squeeze: 1.0,
            times: 1.0,
            top: 80_000.0,
        };
        for (h, kelvin, pascals, density) in [
            (0.0, 288.15, 101_325.0, 1.225),
            (5_000.0, 255.65, 54_019.9, 0.736_1),
            (11_000.0, 216.65, 22_632.0, 0.363_9),
            (15_000.0, 216.65, 12_044.6, 0.193_7),
            (25_000.0, 221.65, 2_511.0, 0.039_46),
            (40_000.0, 251.05, 277.5, 3.851e-3),
            (60_000.0, 245.45, 20.31, 2.883e-4),
        ] {
            let air = earth.at(h).unwrap();
            assert!((air.temperature / kelvin - 1.0).abs() < 1e-3, "{h} {air:?}");
            assert!((air.pressure / pascals - 1.0).abs() < 2e-3, "{h} {air:?}");
            assert!((air.density / density - 1.0).abs() < 2e-3, "{h} {air:?}");
        }
        let home = Atmosphere::HOME;
        assert!((home.at(0.0).unwrap().density - 3.675).abs() < 1e-3);
        assert!((home.at(298.0).unwrap().density / 3.675 - 0.4).abs() < 0.05);
        assert_eq!(home.at(2_400.0), None);
        assert!(home.at(2_399.0).unwrap().density < 2e-6);
        // Without a jump anywhere.
        let mut last = home.at(-50.0).unwrap();
        assert_eq!(Some(last), home.at(0.0));
        for h in 1..2_400 {
            let air = home.at(f64::from(h)).unwrap();
            assert!(air.density < last.density && air.density > 0.0, "{h}");
            assert!((air.temperature - last.temperature).abs() < 0.2, "{h}");
            last = air;
        }
    }
}
