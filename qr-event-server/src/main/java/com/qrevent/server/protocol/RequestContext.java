package com.qrevent.server.protocol;

/**
 * Safe per-request metadata passed to command handlers.
 */
public record RequestContext(String requestId,
                             String sessionToken,
                             String remoteAddress) {
}
