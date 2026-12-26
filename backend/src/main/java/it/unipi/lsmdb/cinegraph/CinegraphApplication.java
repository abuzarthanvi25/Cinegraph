package it.unipi.lsmdb.cinegraph;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
public class CinegraphApplication {

    public static void main(String[] args) {
        SpringApplication.run(CinegraphApplication.class, args);
    }

}
