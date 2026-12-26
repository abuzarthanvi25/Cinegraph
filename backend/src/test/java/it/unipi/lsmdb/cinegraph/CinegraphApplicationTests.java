package it.unipi.lsmdb.cinegraph;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "cinegraph.sync.enabled=false")
class CinegraphApplicationTests {

    @Test
    void contextLoads() {
    }

}
