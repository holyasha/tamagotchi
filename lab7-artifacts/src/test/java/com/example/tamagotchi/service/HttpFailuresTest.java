package com.example.tamagotchi.service;
import org.junit.jupiter.api.Test;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import static org.junit.jupiter.api.Assertions.*;
class HttpFailuresTest {
 @Test void retriesSocketTimeout(){assertTrue(HttpFailures.retryable(new SocketTimeoutException()));}
 @Test void doesNotRetryDnsFailure(){assertFalse(HttpFailures.retryable(new UnknownHostException()));}
}
