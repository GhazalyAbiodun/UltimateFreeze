package io.github.ghazalyabiodun.ultimatefreeze.shizuku

/**
 * Pure validation and quoting rules shared by the privileged UserService and the client engine.
 * Keeping this free of Android types lets plain JVM tests exercise the safety rules directly.
 */
object PrivilegedCommandPolicy {
    private val PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val CLASS_REGEX = Regex("^[A-Za-z_][A-Za-z0-9_.$]*$")

    /** The framework package "android" and malformed names can never be targeted. */
    fun isValidPackage(packageName: String): Boolean =
        PACKAGE_REGEX.matches(packageName) && packageName != "android"

    /**
     * Accepts only fully-qualified `pkg/pkg.Class` entries belonging to [packageName].
     * Shorthand `.Class` names, shell metacharacters, whitespace, path segments and classes
     * outside the package are rejected.
     */
    fun isValidComponent(packageName: String, component: String): Boolean {
        if (!isValidPackage(packageName)) return false
        val separator = component.indexOf('/')
        if (separator <= 0) return false
        if (component.substring(0, separator) != packageName) return false
        val className = component.substring(separator + 1)
        if (className.indexOf('/') >= 0) return false
        if (!CLASS_REGEX.matches(className)) return false
        if (className.contains("..")) return false
        return className.startsWith("$packageName.")
    }

    /** POSIX single-quote escaping for values interpolated into `sh` commands. */
    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
