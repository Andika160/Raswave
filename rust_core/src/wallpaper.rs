//! Lightweight wallpaper metadata validation, visual customization clamping,
//! and RAM-aware decode budget policy for Raswave Start Page.

pub const BUILTIN_WALLPAPER_IDS: [&str; 10] = [
    "mountain_lake_dawn",
    "electric_blue_flow",
    "blue_purple_waves",
    "milky_way_lake",
    "minimal_sunset",
    "cloudscape",
    "golden_abstract",
    "ocean_sunset",
    "midnight_flower",
    "aurora_mountains",
];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WallpaperSourceKind {
    None,
    Builtin,
    Custom,
}

impl WallpaperSourceKind {
    pub fn from_code(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "BUILTIN" => Self::Builtin,
            "CUSTOM" => Self::Custom,
            _ => Self::None,
        }
    }

    pub fn code(self) -> &'static str {
        match self {
            Self::None => "NONE",
            Self::Builtin => "BUILTIN",
            Self::Custom => "CUSTOM",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WallpaperScaleMode {
    Cover,
    Contain,
}

impl WallpaperScaleMode {
    pub fn from_code(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "CONTAIN" => Self::Contain,
            _ => Self::Cover,
        }
    }

    pub fn code(self) -> &'static str {
        match self {
            Self::Cover => "COVER",
            Self::Contain => "CONTAIN",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WallpaperPosition {
    Center,
    Top,
    Bottom,
    Left,
    Right,
}

impl WallpaperPosition {
    pub fn from_code(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "TOP" => Self::Top,
            "BOTTOM" => Self::Bottom,
            "LEFT" => Self::Left,
            "RIGHT" => Self::Right,
            _ => Self::Center,
        }
    }

    pub fn code(self) -> &'static str {
        match self {
            Self::Center => "CENTER",
            Self::Top => "TOP",
            Self::Bottom => "BOTTOM",
            Self::Left => "LEFT",
            Self::Right => "RIGHT",
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct NormalizedWallpaperConfig {
    pub source_kind: WallpaperSourceKind,
    pub builtin_id: String,
    pub blur_dp: f32,
    pub brightness: f32,
    pub overlay_darkness: f32,
    pub opacity: f32,
    pub scale_mode: WallpaperScaleMode,
    pub position: WallpaperPosition,
}

pub fn is_known_builtin_wallpaper(id: &str) -> bool {
    let trimmed = id.trim();
    BUILTIN_WALLPAPER_IDS.iter().any(|known| *known == trimmed)
}

pub fn normalize_wallpaper_config(
    source_code: &str,
    builtin_id: &str,
    blur_dp: f32,
    brightness: f32,
    overlay_darkness: f32,
    opacity: f32,
    scale_code: &str,
    position_code: &str,
) -> NormalizedWallpaperConfig {
    let mut source_kind = WallpaperSourceKind::from_code(source_code);
    let clean_id = builtin_id.trim().to_ascii_lowercase();
    let resolved_id = if source_kind == WallpaperSourceKind::Builtin {
        if is_known_builtin_wallpaper(&clean_id) {
            clean_id
        } else {
            source_kind = WallpaperSourceKind::None;
            String::new()
        }
    } else if is_known_builtin_wallpaper(&clean_id) {
        clean_id
    } else {
        String::new()
    };

    let safe_blur = if blur_dp.is_finite() {
        blur_dp.clamp(0.0, 24.0)
    } else {
        0.0
    };
    let safe_brightness = if brightness.is_finite() {
        brightness.clamp(0.4, 1.6)
    } else {
        1.0
    };
    let safe_overlay = if overlay_darkness.is_finite() {
        overlay_darkness.clamp(0.0, 0.8)
    } else {
        0.35
    };
    let safe_opacity = if opacity.is_finite() {
        opacity.clamp(0.2, 1.0)
    } else {
        1.0
    };

    NormalizedWallpaperConfig {
        source_kind,
        builtin_id: resolved_id,
        blur_dp: safe_blur,
        brightness: safe_brightness,
        overlay_darkness: safe_overlay,
        opacity: safe_opacity,
        scale_mode: WallpaperScaleMode::from_code(scale_code),
        position: WallpaperPosition::from_code(position_code),
    }
}

pub fn recommend_decode_max_dim(
    screen_longest_px: u32,
    is_thumbnail: bool,
    low_ram_mode: bool,
) -> u32 {
    if is_thumbnail {
        return if low_ram_mode { 280 } else { 360 };
    }
    let cap = if low_ram_mode { 1080 } else { 1440 };
    screen_longest_px.clamp(512, cap)
}

pub fn calculate_sample_size(raw_width: u32, raw_height: u32, max_dimension: u32) -> u32 {
    if raw_width == 0 || raw_height == 0 || max_dimension == 0 {
        return 1;
    }
    let mut sample: u32 = 1;
    while (raw_width / sample) > max_dimension || (raw_height / sample) > max_dimension {
        sample = sample.saturating_mul(2);
        if sample >= 64 {
            break;
        }
    }
    sample
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalizes_valid_and_out_of_range_values() {
        let cfg = normalize_wallpaper_config(
            "builtin",
            "AURORA_MOUNTAINS",
            99.0,
            0.1,
            1.5,
            0.0,
            "contain",
            "bottom",
        );
        assert_eq!(cfg.source_kind, WallpaperSourceKind::Builtin);
        assert_eq!(cfg.builtin_id, "aurora_mountains");
        assert_eq!(cfg.blur_dp, 24.0);
        assert_eq!(cfg.brightness, 0.4);
        assert_eq!(cfg.overlay_darkness, 0.8);
        assert_eq!(cfg.opacity, 0.2);
        assert_eq!(cfg.scale_mode, WallpaperScaleMode::Contain);
        assert_eq!(cfg.position, WallpaperPosition::Bottom);
    }

    #[test]
    fn unknown_builtin_id_falls_back_to_none() {
        let cfg = normalize_wallpaper_config(
            "BUILTIN",
            "does_not_exist",
            f32::NAN,
            f32::INFINITY,
            -1.0,
            2.0,
            "invalid",
            "invalid",
        );
        assert_eq!(cfg.source_kind, WallpaperSourceKind::None);
        assert_eq!(cfg.builtin_id, "");
        assert_eq!(cfg.blur_dp, 0.0);
        assert_eq!(cfg.brightness, 1.0);
        assert_eq!(cfg.overlay_darkness, 0.0);
        assert_eq!(cfg.opacity, 1.0);
        assert_eq!(cfg.scale_mode, WallpaperScaleMode::Cover);
        assert_eq!(cfg.position, WallpaperPosition::Center);
    }

    #[test]
    fn decode_budget_and_sample_size_stay_ram_safe() {
        assert_eq!(recommend_decode_max_dim(2400, true, false), 360);
        assert_eq!(recommend_decode_max_dim(2400, true, true), 280);
        assert_eq!(recommend_decode_max_dim(2400, false, true), 1080);
        assert_eq!(recommend_decode_max_dim(2400, false, false), 1440);
        assert_eq!(calculate_sample_size(4000, 3000, 1080), 4);
        assert_eq!(calculate_sample_size(800, 600, 1080), 1);
    }
}
