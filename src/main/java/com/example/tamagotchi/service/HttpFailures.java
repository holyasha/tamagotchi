package com.example.tamagotchi.service;

import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import javax.net.ssl.SSLException;
import java.io.EOFException;
import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

public final class HttpFailures {
    private enum NetworkFailure { TIMEOUT, DISCONNECTED, OTHER }

    private HttpFailures() { }

    public static boolean retryable(Throwable failure) {
        if (failure instanceof RestClientResponseException response) {
            return switch (response.getStatusCode().value()) {
                case 429, 502, 503, 504 -> true;
                default -> false;
            };
        }
        return (failure instanceof ResourceAccessException || failure instanceof IOException)
                && networkFailure(failure) != NetworkFailure.OTHER;
    }

    static boolean isTimeout(Throwable failure) {
        return networkFailure(failure) == NetworkFailure.TIMEOUT;
    }

    private static NetworkFailure networkFailure(Throwable failure) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        NetworkFailure result = NetworkFailure.OTHER;
        for (Throwable cause = failure; cause != null && seen.add(cause); cause = cause.getCause()) {
            if (cause instanceof UnknownHostException || cause instanceof UnresolvedAddressException
                    || cause instanceof SSLException || cause instanceof InterruptedException) {
                return NetworkFailure.OTHER;
            }
            if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException) {
                result = NetworkFailure.TIMEOUT;
            } else if (result == NetworkFailure.OTHER && (cause instanceof SocketException || cause instanceof EOFException)) {
                result = NetworkFailure.DISCONNECTED;
            }
        }
        return result;
    }
}
