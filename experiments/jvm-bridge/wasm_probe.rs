#[no_mangle]
pub extern "C" fn csp_wasm_probe(dynamic: u32) -> u32 {
    csp_jni::probe(dynamic)
}
