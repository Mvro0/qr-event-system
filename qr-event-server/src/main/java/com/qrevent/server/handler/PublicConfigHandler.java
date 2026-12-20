package com.qrevent.server.handler;

import com.google.gson.JsonObject;
import com.qrevent.common.protocol.Response;
import com.qrevent.server.protocol.CommandHandler;
import com.qrevent.server.protocol.RequestContext;
import com.qrevent.server.service.PublicConfigService;
import com.qrevent.server.service.ServiceException;

import java.util.Objects;

/**
 * Returns public event configuration.
 */
public final class PublicConfigHandler implements CommandHandler {

    private final PublicConfigService publicConfigService;

    public PublicConfigHandler(PublicConfigService publicConfigService) {
        this.publicConfigService = Objects.requireNonNull(publicConfigService, "publicConfigService");
    }

    @Override
    public Response handle(JsonObject payload, RequestContext context) throws ServiceException {
        return Response.ok(context.requestId(), publicConfigService.getPublicConfig());
    }
}
