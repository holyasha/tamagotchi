package com.example.tamagotchi.service;
import java.time.Duration;
public final class TimeBudget {
 private final long start=System.nanoTime(); private final long allowance;
 public TimeBudget(Duration allowance){this.allowance=allowance.toNanos();}
 public boolean fits(Duration attempt, Duration reserve, long waitMs){
  long remaining=Math.max(0,allowance-(System.nanoTime()-start));
  return waitMs>=0 && remaining>=attempt.plus(reserve).toNanos() &&
    waitMs<=(remaining-attempt.plus(reserve).toNanos())/1_000_000L;
 }
 public static class Exhausted extends RuntimeException { public Exhausted(){super("Исчерпан бюджет времени");} }
}
