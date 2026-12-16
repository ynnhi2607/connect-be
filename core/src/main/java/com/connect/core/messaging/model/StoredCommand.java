package com.connect.core.messaging.model;

/** An executed command: the hash of the request it was used for and the JSON result it produced. */
public record StoredCommand(byte[] requestHash, String resultJson) {
}
