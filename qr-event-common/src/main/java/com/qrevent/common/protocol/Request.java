package com.qrevent.common.protocol;

import com.google.gson.JsonObject;

/**
 * Request envelope sent from a client to the server.
 */
public final class Request {

    private int version = ProtocolConstants.PROTOCOL_VERSION;
    private String requestId;
    private Command command;
    private String sessionToken;
    private JsonObject payload = new JsonObject();

    public Request() {
        // Required by Gson.
    }

    public Request(String requestId, Command command, String sessionToken, JsonObject payload) {
        this.version = ProtocolConstants.PROTOCOL_VERSION;
        this.requestId = requestId;
        this.command = command;
        this.sessionToken = sessionToken;
        this.payload = payload == null ? new JsonObject() : payload;
    }

    public int getVersion() {
        return version;
    }

    public String getRequestId() {
        return requestId;
    }

    public Command getCommand() {
        return command;
    }

    public String getSessionToken() {
        return sessionToken;
    }

    public JsonObject getPayload() {
        return payload;
    }
}
