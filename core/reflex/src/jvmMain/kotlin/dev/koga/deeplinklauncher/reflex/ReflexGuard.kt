package dev.koga.deeplinklauncher.reflex

import java.security.Permission

/**
 * Blocks process spawns and non-loopback sockets in the host process and records the violation
 * even when the caller swallows the exception, so a behavior session fails on any unfixtured I/O.
 *
 * Relies on SecurityManager: deprecated by JEP 411 and permanently disabled in JDK 24 (JEP 486).
 * Works on the project's JDK 17 toolchain with `-Djava.security.manager=allow`.
 */
public object ReflexGuard {
    private val violations = mutableListOf<String>()

    public class Violation(message: String) : SecurityException(message)

    public fun install() {
        @Suppress("DEPRECATION")
        System.setSecurityManager(object : SecurityManager() {
            override fun checkPermission(perm: Permission) = Unit
            override fun checkPermission(perm: Permission, context: Any?) = Unit

            override fun checkExec(cmd: String) = violation("process exec: $cmd")

            override fun checkConnect(host: String, port: Int) {
                if (port != -1 && host != "localhost" && host != "127.0.0.1") violation("connect: $host:$port")
            }
        })
    }

    /** Returns and clears the violations recorded since the last call. */
    public fun drain(): List<String> = synchronized(violations) { violations.toList().also { violations.clear() } }

    private fun violation(message: String): Nothing {
        synchronized(violations) { violations += message }
        throw Violation("Reflex guard: $message")
    }
}
