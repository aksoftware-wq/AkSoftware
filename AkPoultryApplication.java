package com.aksoftware;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class AkPoultryApplication {
    public static void main(String[] args) {
        SpringApplication.run(AkPoultryApplication.class, args);
        System.out.println("====================================================");
        System.out.println("AK SOFTWARE STARTED! Open: http://localhost:8080");
        System.out.println("====================================================");
    }
}
