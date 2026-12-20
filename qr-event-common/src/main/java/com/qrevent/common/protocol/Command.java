package com.qrevent.common.protocol;

/**
 * Commands defined by the QR Event System protocol.
 *
 * <p>Phase 1 defines the command names only; server-side handlers are
 * implemented in later phases.</p>
 */
public enum Command {
    // Public
    PING,
    GET_PUBLIC_CONFIG,
    REGISTER,

    // Admin authentication
    ADMIN_LOGIN,
    LOGOUT,

    // Admin registration and ticket operations
    ADMIN_LIST_REGISTRATIONS,
    ADMIN_GET_PAYMENT_PROOF,
    ADMIN_DECIDE,
    ADMIN_RESEND_TICKET,
    ADMIN_GET_TICKET_QR,

    // Admin volunteer operations
    ADMIN_LIST_VOLUNTEERS,
    ADMIN_ADD_VOLUNTEER,
    ADMIN_TOGGLE_VOLUNTEER,

    // Admin settings
    ADMIN_GET_SETTINGS,
    ADMIN_UPDATE_SETTINGS,

    // Admin reports and announcements
    ADMIN_EXPORT_CSV,
    ADMIN_BACKUP_DB,
    ADMIN_GET_SUMMARY,
    ADMIN_SEND_ANNOUNCEMENT,
    ADMIN_LIST_ANNOUNCEMENTS,

    // Volunteer
    VOLUNTEER_LOGIN,
    VOLUNTEER_PING,
    VOLUNTEER_CHECK_TICKET,
    VOLUNTEER_CHECK_ATTENDEE,
    VOLUNTEER_LOOKUP,
    GET_ANNOUNCEMENTS
}
