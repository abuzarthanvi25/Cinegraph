package it.unipi.lsmdb.cinegraph.config;

import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Credentials;
import it.unipi.lsmdb.cinegraph.service.AccountService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AdminSeed {
    @Bean public ApplicationRunner seedAdmin(AccountService accounts,@Value("${cinegraph.admin.username:}") String username,@Value("${cinegraph.admin.password:}") String password) {
        return args->{ if(!username.isBlank()||!password.isBlank()) accounts.seedAdmin(new Credentials(username,password)); };
    }
}
