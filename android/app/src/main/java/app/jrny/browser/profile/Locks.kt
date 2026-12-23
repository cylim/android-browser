package app.jrny.browser.profile

/** Something the person opens with their fingerprint, face or screen lock (SPEC, "Locks"). */
sealed interface Lock {
    /** A Profile with "Lock this Profile" on. */
    data class Profile(val id: ProfileId) : Lock

    /** Every Profile's Private Tabs, while "Lock Private Tabs when you leave" is on. */
    data object PrivateTabs : Lock
}

/**
 * What the person has unlocked since they last came back to the app. Leaving the app starts again
 * from [NONE], so every lock that is on closes. A lock that is off never needs unlocking.
 */
data class Unlocked(val locks: Set<Lock>) {

    /**
     * What keeps the window from showing [profile]: the Profile's own lock while [profileLocked],
     * and the Private Tabs' while one is [privateShown] and [lockPrivate] is on. Empty when it can
     * be shown. One unlock opens them all.
     */
    fun covering(profile: ProfileId, profileLocked: Boolean, privateShown: Boolean, lockPrivate: Boolean): Set<Lock> = buildSet {
        if (profileLocked) add(Lock.Profile(profile))
        if (privateShown && lockPrivate) add(Lock.PrivateTabs)
    } - locks

    /**
     * What must be unlocked before something reads or removes the Profiles [locked] (those with
     * their lock on), such as exporting a backup or deleting one of them.
     */
    fun before(locked: Collection<ProfileId>): Set<Lock> = locked.map { Lock.Profile(it) }.toSet() - locks

    fun with(opened: Set<Lock>) = Unlocked(locks + opened)

    companion object {
        val NONE = Unlocked(emptySet())
    }
}
