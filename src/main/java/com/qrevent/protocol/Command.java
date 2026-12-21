package com.qrevent.protocol;

/**
 * Every command the server understands. Commands outside this list are
 * rejected with {@link ResponseCode#UNKNOWN_COMMAND}.
 */
public enum Command {
    // Public
    PING,
    GET_PUBLIC_CONFIG,
    REGISTER,

    // Admin
    ADMIN_LOGIN,
    LOGOUT,
    ADMIN_LIST_REGISTRATIONS,
    ADMIN_GET_PAYMENT_PROOF,
    ADMIN_DECIDE,
    ADMIN_GET_TICKET_QR,
    ADMIN_RESEND_TICKET,
    ADMIN_LIST_VOLUNTEERS,
    ADMIN_ADD_VOLUNTEER,
    ADMIN_TOGGLE_VOLUNTEER,

    // Volunteer
    VOLUNTEER_LOGIN,
    VOLUNTEER_PING,
    VOLUNTEER_CHECK_TICKET,
    VOLUNTEER_CHECK_ATTENDEE,
    VOLUNTEER_LOOKUP
}
