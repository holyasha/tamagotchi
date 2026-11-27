package com.example.tamagotchi.service;
import com.example.tamagotchi.config.RecommendationSettings;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.*;
import org.springframework.stereotype.Component;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

@Component
public class RecommendationRetry {
 private static final Logger log=LoggerFactory.getLogger(RecommendationRetry.class);
 private final RecommendationSettings cfg; private final MeterRegistry metrics;
 public RecommendationRetry(RecommendationSettings cfg,MeterRegistry metrics){this.cfg=cfg;this.metrics=metrics;}
 public <T>T execute(Supplier<T> call){
  TimeBudget budget=new TimeBudget(cfg.budget());
  for(int attempt=1;attempt<=cfg.maxAttempts();attempt++){
   if(!budget.fits(cfg.attemptAllowance(),cfg.reserve(),0)) {
    metrics.counter("pet.recommendation.operations","result","budget_exhausted").increment();
    throw new TimeBudget.Exhausted();
   }
   log.atInfo().addKeyValue("event","recommendation.attempt").addKeyValue("attempt",attempt).log("Попытка чтения рекомендаций");
   try{
    T value=call.get();
    metrics.counter("pet.recommendation.attempts","result","success").increment();
    metrics.counter("pet.recommendation.operations","result","success").increment(); return value;
   }catch(RuntimeException ex){
    metrics.counter("pet.recommendation.attempts","result","failure").increment();
    if(attempt>=cfg.maxAttempts()||!HttpFailures.retryable(ex)){
     metrics.counter("pet.recommendation.operations","result","failure").increment(); throw ex;
    }
    long base=cfg.initialWait().toMillis();
    long delay=Math.round(base*(1-cfg.jitter()+2*cfg.jitter()*ThreadLocalRandom.current().nextDouble()));
    if(!budget.fits(cfg.attemptAllowance(),cfg.reserve(),delay)){
     metrics.counter("pet.recommendation.operations","result","budget_exhausted").increment();
     throw new TimeBudget.Exhausted();
    }
    metrics.counter("pet.recommendation.retries").increment();
    log.atWarn().addKeyValue("event","recommendation.retry").addKeyValue("attempt",attempt+1)
      .addKeyValue("delayMs",delay).log("Повтор безопасного GET");
    try{Thread.sleep(delay);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}
   }
  }
  throw new IllegalStateException("Недостижимое состояние");
 }
}
