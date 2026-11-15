package com.cmpe172.rental;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

// Boot auto-configures the DispatcherServlet, the front controller for every request.
@SpringBootApplication
@EnableScheduling // the return-due agent
public class EquipmentRentalApplication {

    public static void main(String[] args) {
        SpringApplication.run(EquipmentRentalApplication.class, args);
    }
}
