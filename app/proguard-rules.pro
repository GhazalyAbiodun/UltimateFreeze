# Shizuku instantiates UserService classes reflectively from the APK.
-keep class io.github.ghazalyabiodun.ultimatefreeze.shizuku.UltimateFreezeUserService { *; }

# AIDL Binder interfaces.
-keep class io.github.ghazalyabiodun.ultimatefreeze.shizuku.IUltimateFreezeService { *; }
-keep class io.github.ghazalyabiodun.ultimatefreeze.shizuku.IUltimateFreezeService$** { *; }
-keep class * implements android.os.IInterface {
    static final java.lang.String DESCRIPTOR;
}

# Shizuku runtime and Binder helpers.
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**
