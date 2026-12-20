package com.qrevent.common.protocol;

import com.google.gson.JsonObject;

/**
 * Response envelope sent from the server to a client.
 */
public final class Response {

    private int version = ProtocolConstants.PROTOCOL_VERSION;
    private String requestId;
    private boolean success;
    private ResponseCode code;
    private String message;
    private JsonObject payload = new JsonObject();

    public Response() {
        // Required by Gson.
    }

    private Response(String requestId, boolean success, ResponseCode code, String message, JsonObject payload) {
        this.version = ProtocolConstants.PROTOCOL_VERSION;
        this.requestId = requestId;
        this.success = success;
        this.code = code;
        this.message = message;
        this.payload = payload == null ? new JsonObject() : payload;
    }

    public static Response ok(String requestId, JsonObject payload) {
        return new Response(requestId, true, ResponseCode.OK, "OK", payload);
    }

    public static Response error(String requestId, ResponseCode code, String message) {
        if (code == null || code == ResponseCode.OK) {
            throw new IllegalArgumentException("Error responses require a non-OK response code");
        }
        return new Response(requestId, false, code, message, new JsonObject());
    }

    public int getVersion() {
        return version;
    }

    public String getRequestId() {
        return requestId;
    }

    public boolean isSuccess() {
        return success;
    }

    public ResponseCode getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public JsonObject getPayload() {
        return payload;
    }
}
