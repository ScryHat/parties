package com.groupexp.group;

/**
 * Notified by {@link GroupService} whenever a group is explicitly, permanently deleted via
 * {@link GroupService#deleteGroup(String)}. Groups are never implicitly deleted merely for
 * becoming empty -- {@link GroupService#leaveGroup(java.util.UUID)} and
 * {@link GroupService#removeMember(String, java.util.UUID)} leave an emptied group in place as a
 * normal, addressable group -- so this listener fires only as the direct result of an explicit
 * delete, never as a side effect of membership changes.
 * <p>
 * This is the seam other subsystems (persistence, networking, XP reservations, ...) use to clean
 * up their own runtime state tied to a group's lifetime without {@link GroupService} needing any
 * knowledge of them. Listeners are invoked synchronously, on the calling thread, after the group
 * has already been removed from {@link GroupService}'s internal state -- the {@link Group} handed
 * to {@link #onGroupDeleted(Group)} is a final snapshot and must not be mutated.
 */
@FunctionalInterface
public interface GroupLifecycleListener {

    /**
     * Called once a group has been explicitly deleted from its owning {@link GroupService}.
     *
     * @param group the deleted group, as it existed immediately before removal
     */
    void onGroupDeleted(Group group);
}
