package com.qrevent.server.handler;

import com.google.gson.JsonObject;
import com.qrevent.common.protocol.Response;
import com.qrevent.server.protocol.CommandHandler;
import com.qrevent.server.protocol.RequestContext;

/**
 * Public connectivity check.
 */
public final class PingHandler implements CommandHandler {

    @Override
    public Response handle(JsonObject payload, RequestContext context) {
        JsonObject responsePayload = new JsonObject();
        responsePayload.addProperty("pong", true);
        return Response.ok(context.requestId(), responsePayload);
    }
}
