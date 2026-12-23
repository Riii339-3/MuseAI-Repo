package dev.nativebridge.gradle;

/** How much of the scanned dependencies becomes C++ and Rust API. */
public enum ScanMode {
    /** Everything that is not excluded. */
    ALL_DEPENDENCIES,
    /** Only what is reachable from the configured roots. */
    REACHABLE,
    /** Everything, but Jenny proxies only for what is reachable from the configured roots. */
    HYBRID
}
