package it.unipi.lsmdb.cinegraph.config;

import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Credentials;
import it.unipi.lsmdb.cinegraph.service.AccountService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AdminSeed {
    @Bean
    @org.springframework.context.annotation.Profile("prod")
    public ApplicationRunner verifyProductionSecret(@Value("${JWT_SECRET}") String secret) {
        return args->{if(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<32) throw new IllegalStateException("Production JWT_SECRET needs at least 32 bytes");};
    }
    @Bean public ApplicationRunner seedAdmin(AccountService accounts,@Value("${cinegraph.admin.username:}") String username,@Value("${cinegraph.admin.password:}") String password) {
        return args->{ if(!username.isBlank()||!password.isBlank()) accounts.seedAdmin(new Credentials(username,password)); };
    }
}
