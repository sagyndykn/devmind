package com.devmind;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class DevMind {
  public static void main(String[] args) {
    SpringApplication.run(DevMind.class, args);
  }
}
