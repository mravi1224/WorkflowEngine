package com.engine.engine_server.engine;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.security.SecureRandom;

@Component
@Profile("!api")
public class WorkerIdentity {
    private final String id;

    public WorkerIdentity() {
        String hostname;
        try {
            hostname = InetAddress.getLocalHost().getHostName();
        } catch (Exception exception) {
            hostname = "unknown-host";
        }
        this.id = hostname + "-" + ProcessHandle.current().pid() + "-"
                + randomHex(6);
    }

    public String id() {
        return id;
    }

    private String randomHex(int length) {
        StringBuilder value = new StringBuilder(length);
        SecureRandom random = new SecureRandom();
        char[] hex = "0123456789abcdef".toCharArray();
        byte[] bytes = new byte[length];
        random.nextBytes(bytes);
        for (byte one : bytes) {
            value.append(hex[(one & 0xff) % hex.length]);
        }
        return value.toString();
    }
}
