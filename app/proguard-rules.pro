# Libraries in use ship their own R8 rules (Media3, OkHttp, Coil, coroutines and
# kotlinx.serialization); the app needs no keeps of its own. R8 runs in full mode (the
# default since AGP 8). The mapping file for reading a release stack trace is
# app/build/outputs/mapping/release/mapping.txt: the release workflow attaches it to each release.

# The log people share names exceptions, so those keep their names.
-keepnames class * extends java.lang.Throwable

# Release builds send no debug, verbose or info lines to logcat: the calls (and the strings
# they build) are removed. Warnings and errors still reach logcat as written, with any exception
# they carry: only the log file is cleaned (cleanLog).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
