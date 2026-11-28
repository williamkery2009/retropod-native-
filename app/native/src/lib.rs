fn progress(position: i64, duration: i64) -> i32 {
    if duration <= 0 { return 0; }
    ((position.clamp(0, duration) as i128 * 1000) / duration as i128) as i32
}
#[no_mangle]
pub extern "system" fn Java_com_retropod_app_NativeCore_progressPermille(
    _env: *mut std::ffi::c_void, _object: *mut std::ffi::c_void, position: i64, duration: i64
) -> i32 { progress(position, duration) }
#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn bounds() { assert_eq!(progress(5,10),500); assert_eq!(progress(15,10),1000); assert_eq!(progress(-1,10),0); assert_eq!(progress(1,0),0); }
}
