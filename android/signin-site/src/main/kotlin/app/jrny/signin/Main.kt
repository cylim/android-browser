package app.jrny.signin

/**
 * Runs the sign-in test site on this machine until it is stopped, on the port given as the first
 * argument (8790 by default). `adb reverse tcp:8790 tcp:8790` lets a device open it.
 */
fun main(args: Array<String>) {
    val site = SignInSite(port = args.firstOrNull()?.toInt() ?: 8790)
    println("Sign-in test site on 127.0.0.1:${site.port}. On a device, first run: adb reverse tcp:${site.port} tcp:${site.port}")
    listOf(APP, FORUM, PROVIDER).forEach { println("  ${site.url(it)}") }
    println("Accounts: ${ACCOUNTS.joinToString { it.username }}. Each password is the username and \"-password\". Two-step code: $TWO_STEP_CODE.")
    println("Stop it with Ctrl+C.")
    Thread.currentThread().join()
}
