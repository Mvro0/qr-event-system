package com.qrevent.server.protocol;

import com.google.gson.JsonObject;
import com.qrevent.common.protocol.Command;

/**
 * Validated protocol request envelope.
 */
public record ParsedRequest(String requestId,
                            Command command,
                            String sessionToken,
                            JsonObject payload) {
}
