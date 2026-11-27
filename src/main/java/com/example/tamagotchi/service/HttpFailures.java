package com.example.tamagotchi.service;
import org.springframework.web.client.RestClientResponseException;
import java.net.*;
import java.io.EOFException;
import java.util.*;
public final class HttpFailures {
 private HttpFailures(){}
 public static boolean retryable(Throwable f){
  Set<Throwable> seen=Collections.newSetFromMap(new IdentityHashMap<>());
  for(Throwable c=f;c!=null&&seen.add(c);c=c.getCause()){
   if(c instanceof RestClientResponseException r) return Set.of(429,502,503,504).contains(r.getStatusCode().value());
   if(c instanceof java.net.http.HttpTimeoutException || c instanceof SocketTimeoutException ||
      c instanceof ConnectException || c instanceof SocketException || c instanceof EOFException) return true;
   if(c instanceof UnknownHostException || c instanceof javax.net.ssl.SSLException) return false;
  } return false;
 }
}
