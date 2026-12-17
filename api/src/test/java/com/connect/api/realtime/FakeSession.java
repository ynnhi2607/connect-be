package com.connect.api.realtime;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.http.HttpHeaders;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketExtension;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

/** Thread-safe stand-in for a socket: records frames and close status, optionally stalls on send. */
final class FakeSession implements WebSocketSession {

    interface Sender {
        void send(String payload) throws Exception;
    }

    final List<String> sent = new CopyOnWriteArrayList<>();
    volatile CloseStatus closedWith;
    private final String id;
    private final Sender sender;
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();

    FakeSession(String id, Sender sender) {
        this.id = id;
        this.sender = sender;
    }

    @Override
    public void sendMessage(WebSocketMessage<?> message) throws IOException {
        String payload = (String) message.getPayload();
        try {
            sender.send(payload);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        } catch (Exception failure) {
            throw new IOException(failure);
        }
        sent.add(payload);
    }

    @Override
    public void close(CloseStatus status) {
        if (closedWith == null) {
            closedWith = status;
        }
    }

    @Override
    public void close() {
        close(CloseStatus.NORMAL);
    }

    @Override
    public boolean isOpen() {
        return closedWith == null;
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public URI getUri() {
        return null;
    }

    @Override
    public HttpHeaders getHandshakeHeaders() {
        return new HttpHeaders();
    }

    @Override
    public Map<String, Object> getAttributes() {
        return attributes;
    }

    @Override
    public Principal getPrincipal() {
        return null;
    }

    @Override
    public InetSocketAddress getLocalAddress() {
        return null;
    }

    @Override
    public InetSocketAddress getRemoteAddress() {
        return null;
    }

    @Override
    public String getAcceptedProtocol() {
        return null;
    }

    @Override
    public void setTextMessageSizeLimit(int messageSizeLimit) {
    }

    @Override
    public int getTextMessageSizeLimit() {
        return 0;
    }

    @Override
    public void setBinaryMessageSizeLimit(int messageSizeLimit) {
    }

    @Override
    public int getBinaryMessageSizeLimit() {
        return 0;
    }

    @Override
    public List<WebSocketExtension> getExtensions() {
        return List.of();
    }
}
