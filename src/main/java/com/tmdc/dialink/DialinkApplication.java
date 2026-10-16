package com.tmdc.dialink;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class DialinkApplication {

    public static void main(String[] args) {
        SpringApplication.run(DialinkApplication.class, args);
    }

}
