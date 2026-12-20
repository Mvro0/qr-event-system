package com.qrevent.server.handler;

import com.google.gson.JsonObject;
import com.qrevent.common.protocol.Response;
import com.qrevent.server.protocol.CommandHandler;
import com.qrevent.server.protocol.RequestContext;
import com.qrevent.server.service.RegistrationService;
import com.qrevent.server.service.ServiceException;

import java.util.Objects;

/**
 * Handles public registration submissions.
 */
public final class RegisterHandler implements CommandHandler {

    private final RegistrationService registrationService;

    public RegisterHandler(RegistrationService registrationService) {
        this.registrationService = Objects.requireNonNull(registrationService, "registrationService");
    }

    @Override
    public Response handle(JsonObject payload, RequestContext context) throws ServiceException {
        long registrationId = registrationService.register(payload, context.remoteAddress());
        JsonObject responsePayload = new JsonObject();
        responsePayload.addProperty("registrationId", registrationId);
        responsePayload.addProperty("status", "pending");
        return Response.ok(context.requestId(), responsePayload);
    }
}
