package dk.buzzklima.app.portal

object PortalDue {
    fun check(signedIn: Boolean, status: String, at: Long, now: Long, opened: Boolean) =
        PortalStore.due(PortalStore.State(signedIn = signedIn, status = status, checkedAt = at), now, opened)
}
