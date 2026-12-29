# Optional runtime integrations referenced by transitive libraries.
# These are not required for DroidShow desktop packaging/runtime.
-dontwarn org.objectweb.asm.**
# Pack200 support in commons-compress extends ASM classes, so its own members look unresolved too.
-dontwarn org.apache.commons.compress.harmony.**
-dontwarn org.brotli.dec.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.slf4j.impl.**
-dontwarn sun.font.**
-dontwarn sun.misc.**

# commons-compress looks up 7z compression methods with Class.getEnumConstants(), which calls
# values() by name. Without this rule the build succeeds, but no 7z archive can be opened.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# JNA resolves native methods and library interface proxies by name at runtime.
-keep class com.sun.jna.** { *; }
-keepclassmembers class * implements com.sun.jna.Library {
    *;
}
-dontwarn com.sun.jna.**
