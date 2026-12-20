package com.qrevent.server.protocol;

import com.google.gson.JsonObject;
import com.qrevent.common.protocol.Command;
import com.qrevent.common.protocol.JsonCodec;
import com.qrevent.common.protocol.Response;
import com.qrevent.common.protocol.ResponseCode;
import com.qrevent.server.handler.PingHandler;
import com.qrevent.server.handler.PublicConfigHandler;
import com.qrevent.server.handler.RegisterHandler;
import com.qrevent.server.service.PublicConfigService;
import com.qrevent.server.service.RegistrationService;
import com.qrevent.server.service.ServiceException;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Routes parsed requests to Phase 2 command handlers and encodes responses.
 */
public final class RequestRouter {

    private static final Logger LOGGER = Logger.getLogger(RequestRouter.class.getName());

    private static final byte[] FALLBACK_INTERNAL_ERROR = (
            "{\"version\":1,\"requestId\":null,\"success\":false,\"code\":\"INTERNAL_ERROR\","
                    + "\"message\":\"Internal server error\",\"payload\":{}}")
            .getBytes(StandardCharsets.UTF_8);

    private final JsonCodec jsonCodec;
    private final RequestParser requestParser;
    private final Map<Command, CommandHandler> handlers;

    public RequestRouter(JsonCodec jsonCodec,
                         RequestParser requestParser,
                         Map<Command, CommandHandler> handlers) {
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec");
        this.requestParser = Objects.requireNonNull(requestParser, "requestParser");
        EnumMap<Command, CommandHandler> copy = new EnumMap<>(Command.class);
        copy.putAll(Objects.requireNonNull(handlers, "handlers"));
        this.handlers = Collections.unmodifiableMap(copy);
    }

    /**
     * Creates the router with the Phase 2 public command set. Admin and
     * volunteer commands remain unimplemented and resolve to UNKNOWN_COMMAND.
     */
    public static RequestRouter forPhase2(JsonCodec jsonCodec,
                                         PublicConfigService publicConfigService,
                                         RegistrationService registrationService) {
        Objects.requireNonNull(publicConfigService, "publicConfigService");
        Objects.requireNonNull(registrationService, "registrationService");
        EnumMap<Command, CommandHandler> handlers = new EnumMap<>(Command.class);
        handlers.put(Command.PING, new PingHandler());
        handlers.put(Command.GET_PUBLIC_CONFIG, new PublicConfigHandler(publicConfigService));
        handlers.put(Command.REGISTER, new RegisterHandler(registrationService));
        return new RequestRouter(jsonCodec, new RequestParser(jsonCodec), handlers);
    }

    /**
     * Processes one complete frame and always returns a protocol response.
     */
    public Response handle(byte[] framePayload, String remoteAddress) {
        final ParsedRequest request;
        try {
            request = requestParser.parse(framePayload);
        } catch (EnvelopeException e) {
            return Response.error(e.getRequestId(), e.getCode(), e.getMessage());
        }

        CommandHandler handler = handlers.get(request.command());
        if (handler == null) {
            return Response.error(request.requestId(), ResponseCode.UNKNOWN_COMMAND,
                    "Unknown or unsupported command");
        }

        try {
            Response response = handler.handle(request.payload(),
                    new RequestContext(request.requestId(), request.sessionToken(), remoteAddress));
            if (response == null) {
                LOGGER.log(Level.SEVERE, "Handler returned null response for " + request.command().name());
                return Response.error(request.requestId(), ResponseCode.INTERNAL_ERROR, "Internal server error");
            }
            return response;
        } catch (ServiceException e) {
            return Response.error(request.requestId(), e.getCode(), e.getMessage());
        } catch (RuntimeException e) {
            LOGGER.log(Level.SEVERE, "Unhandled error processing command "
                    + request.command().name() + ": " + e.getClass().getSimpleName());
            return Response.error(request.requestId(), ResponseCode.INTERNAL_ERROR, "Internal server error");
        }
    }

    public byte[] encode(Response response) {
        Objects.requireNonNull(response, "response");
        try {
            return jsonCodec.toJson(response).getBytes(StandardCharsets.UTF_8);
        } catch (RuntimeException e) {
            LOGGER.log(Level.SEVERE, "Failed to serialize protocol response: "
                    + e.getClass().getSimpleName());
            return FALLBACK_INTERNAL_ERROR;
        }
    }

    public byte[] encodeError(String requestId, ResponseCode code, String message) {
        return encode(Response.error(requestId, code, message));
    }
}
