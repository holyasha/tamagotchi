package com.example.tamagotchi.service;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import static org.junit.jupiter.api.Assertions.*;
class TimeBudgetTest {
 @Test void acceptsAttemptInsideBudget(){var b=new TimeBudget(Duration.ofSeconds(3));assertTrue(b.fits(Duration.ofSeconds(1),Duration.ofMillis(100),200));}
 @Test void rejectsAttemptOutsideBudget(){var b=new TimeBudget(Duration.ofMillis(500));assertFalse(b.fits(Duration.ofSeconds(1),Duration.ZERO,0));}
}
