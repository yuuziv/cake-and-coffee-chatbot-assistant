package vn.doancnpm;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Application entry point. Domain capabilities will be separated into
 * feature packages under vn.doancnpm rather than horizontal global layers.
 */
@SpringBootApplication
public class CoffeeCakeApplication {
    public static void main(String[] args) {
        SpringApplication.run(CoffeeCakeApplication.class, args);
    }
}
