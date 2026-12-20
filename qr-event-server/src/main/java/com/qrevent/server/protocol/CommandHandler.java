package com.qrevent.server.protocol;

import com.google.gson.JsonObject;
import com.qrevent.common.protocol.Response;
import com.qrevent.server.service.ServiceException;

/**
 * Handles one supported protocol command.
 */
@FunctionalInterface
public interface CommandHandler {

    Response handle(JsonObject payload, RequestContext context) throws ServiceException;
}
