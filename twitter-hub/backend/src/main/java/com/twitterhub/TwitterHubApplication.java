package com.twitterhub;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class TwitterHubApplication {
    public static void main(String[] args) {
        SpringApplication.run(TwitterHubApplication.class, args);
    }
}
