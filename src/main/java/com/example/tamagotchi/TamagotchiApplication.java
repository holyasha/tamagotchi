package com.example.tamagotchi;
import com.example.tamagotchi.config.RecommendationSettings;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
@SpringBootApplication
@EnableConfigurationProperties(RecommendationSettings.class)
public class TamagotchiApplication {
 public static void main(String[] args) { SpringApplication.run(TamagotchiApplication.class, args); }
}
