package dev.cspinspector.adapter.nativecore;

/** The bounded local request ABI used by the Rust validation build. */
public final class RustBindings {
    private RustBindings() {}

    public static native int evaluate(byte[] policy, int dynamic);
    public static native int inline(byte[] observation, int flags);
    public static native int external(byte[] observation, int flags);
    public static native byte[] review(byte[] policy);
}
