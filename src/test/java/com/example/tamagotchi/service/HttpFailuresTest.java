package com.example.tamagotchi.service;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.channels.UnresolvedAddressException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpFailuresTest {
    @Test
    void retriesSocketTimeout() {
        var failure = new ResourceAccessException("Timeout", new SocketTimeoutException());
        assertTrue(HttpFailures.retryable(failure));
        assertTrue(HttpFailures.isTimeout(failure));
    }

    @Test
    void doesNotRetryDnsFailure() {
        assertFalse(HttpFailures.retryable(new UnknownHostException()));
    }

    @Test
    void doesNotRetryJdkConnectionFailureCausedByDns() {
        var connection = new ConnectException();
        connection.initCause(new UnresolvedAddressException());
        var failure = new ResourceAccessException("DNS", connection);
        assertFalse(HttpFailures.retryable(failure));
    }
}
