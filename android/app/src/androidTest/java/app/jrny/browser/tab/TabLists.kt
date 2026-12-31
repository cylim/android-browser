package app.jrny.browser.tab

import app.jrny.browser.profile.ProfileId

/** The Tab list of the first window alone showing [profile]: where a test with one window works. */
fun firstWindow(profile: ProfileId): TabList = TabList.alone(profile, WindowSlot.First)
