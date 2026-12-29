package io.github.ghazalyabiodun.ultimatefreeze.shizuku;

/**
 * Privileged UserService bound through Shizuku (uid 2000 shell or uid 0 if Shizuku runs as root).
 * Every method returns a JSON document so the client can inspect per-layer results.
 */
interface IUltimateFreezeService {
    void destroy() = 16777114;
    String ping() = 1;
    String applyLockdown(String packageName, in String[] components, boolean hardLock, boolean disableComponents) = 2;
    String restoreApp(String packageName, in String[] disabledComponents) = 3;
    String enableComponents(String packageName, in String[] components) = 4;
    String restoreSystemRestrictions(String packageName) = 5;
    String applySelfProtection(String packageName) = 6;
    String daemonInfo() = 7;
    String systemSnapshot() = 8;
}
