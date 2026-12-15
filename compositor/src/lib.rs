// SPDX-License-Identifier: GPL-3.0-or-later
//! AndroKern compositor crate.
//!
//! Phase 1 skeleton: the library loads in the app, reports its version, and is built, tested and packaged by CI.
//! The working Smithay compositor from the S3/S4 spikes (`spikes/s3-compositor`) moves in here in Phase 3.

use jni::objects::JClass;
use jni::sys::jstring;
use jni::JNIEnv;

/// Crate version, reported to the app so `doctor` can show which compositor build is installed.
pub fn version() -> &'static str {
    env!("CARGO_PKG_VERSION")
}

#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_CompositorBridge_nativeVersion(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    #[cfg(target_os = "android")]
    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(log::LevelFilter::Info)
            .with_tag("AndroKernCompositor"),
    );
    log::info!("compositor library {} loaded", version());
    env.new_string(version())
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn version_is_semver_like() {
        let v = version();
        assert_eq!(v.split('.').count(), 3, "version {v}");
        assert!(v.split('.').all(|p| p.parse::<u32>().is_ok()));
    }
}
