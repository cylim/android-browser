package app.jrny.browser.ui

import app.jrny.browser.LinkOffer
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.TabId

/** Profiles for UI tests that don't need a database: two Profiles, recording what was asked. */
object TestProfiles {
    val personal = Profile(ProfileId("test-1"), "Personal", ProfileColor.Blue, ProfileIcon.Person)
    val work = Profile(ProfileId("test-2"), "Work", ProfileColor.Teal, ProfileIcon.Build)

    fun ui(
        active: Profile = personal,
        all: List<Profile> = listOf(personal, work),
        switched: MutableList<Profile> = mutableListOf(),
        edited: MutableList<Profile?> = mutableListOf(),
        reordered: MutableList<List<Profile>> = mutableListOf(),
    ) = ProfilesUi(all, active, pendingDeletions = 0, switchTo = { switched += it }, edit = { edited += it }, reorder = { reordered += it })
}

/** Tabs for UI tests that don't need a database, recording what was asked. */
object TestTabs {
    fun tab(id: Long, title: String = "", url: String? = null, selected: Boolean = false, bookmarkId: Long? = null, shownAt: Long = System.currentTimeMillis()) =
        SavedTab(TabId(id), TestProfiles.personal.id, url, title, scrollY = 0, selected = selected, bookmarkId = bookmarkId, shownAt = shownAt)

    val one = tab(1, "one navigate", "http://example.com/one", selected = true)

    fun ui(
        all: List<SavedTab> = listOf(one),
        selected: SavedTab = all.first { it.selected },
        selectedIds: MutableList<TabId> = mutableListOf(),
        closed: MutableList<TabId> = mutableListOf(),
        closedAll: MutableList<Unit> = mutableListOf(),
        opened: MutableList<Unit> = mutableListOf(),
        moved: MutableList<Profile> = mutableListOf(),
        openedIn: MutableList<Profile> = mutableListOf(),
        incomingLink: Boolean = false,
        dismissIncomingLink: () -> Unit = {},
        pins: PinsUi = PinsUi(),
        reordered: MutableList<List<TabId>> = mutableListOf(),
        inactiveTabs: Boolean = false,
        closedInactive: MutableList<List<TabId>> = mutableListOf(),
        grid: Boolean = false,
        setGrid: (Boolean) -> Unit = {},
        preview: (SavedTab) -> androidx.compose.ui.graphics.ImageBitmap? = { null },
        keepPreview: (SavedTab, String, androidx.compose.ui.graphics.ImageBitmap) -> Unit = { _, _, _ -> },
        movedTabs: MutableList<Pair<List<TabId>, Profile>> = mutableListOf(),
        pinnedTabs: MutableList<List<TabId>> = mutableListOf(),
        sidebarCollapsed: Boolean = false,
        setSidebarCollapsed: (Boolean) -> Unit = {},
        otherWindow: Profile? = null,
        movedToWindow: MutableList<TabId> = mutableListOf(),
    ) = TabsUi(
        all,
        selected,
        select = { selectedIds += it },
        close = { closed += it },
        closeAll = { closedAll += Unit },
        reorder = { reordered += it },
        inactiveTabs = inactiveTabs,
        closeInactive = { closedInactive += it },
        open = { opened += Unit },
        move = { moved += it },
        openIn = { openedIn += it },
        moveTabs = { tabs, profile -> movedTabs += tabs.map { it.id } to profile },
        pinTabs = { tabs -> pinnedTabs += tabs.map { it.id } },
        linkOffer = if (incomingLink) LinkOffer.Opened(selected.id) else null,
        dismissIncomingLink = dismissIncomingLink,
        pins = pins,
        grid = grid,
        setGrid = setGrid,
        preview = preview,
        keepPreview = keepPreview,
        sidebarCollapsed = sidebarCollapsed,
        setSidebarCollapsed = setSidebarCollapsed,
        otherWindow = otherWindow,
        moveToOtherWindow = { movedToWindow += it.id },
    )
}
