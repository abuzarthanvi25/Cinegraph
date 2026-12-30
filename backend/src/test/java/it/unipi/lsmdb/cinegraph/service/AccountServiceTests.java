package it.unipi.lsmdb.cinegraph.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import it.unipi.lsmdb.cinegraph.dto.AccountDtos.AccountEdit;
import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Credentials;
import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository;
import it.unipi.lsmdb.cinegraph.repository.mongo.UserRepository;
import java.util.Date;
import java.util.function.Function;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

class AccountServiceTests {
  private UserRepository users;
  private MutationRepository mongo;
  private AccountService service;
  private TokenService tokens;
  private BCryptPasswordEncoder passwords;

  @BeforeEach
  void setup() {
    users = mock(UserRepository.class);
    mongo = mock(MutationRepository.class);
    passwords = new BCryptPasswordEncoder(4);
    tokens = new TokenService("account-tests-secret-at-least-thirty-two-bytes");
    service = new AccountService(users, mongo, mock(SyncService.class), passwords, tokens);
  }

  @Test
  void importedAccountsCannotLogin() {
    when(users.findByUsername("viewer_test"))
        .thenReturn(new Document("_id", "imported").append("passwordHash", "!"));
    var failure =
        assertThrows(
            ResponseStatusException.class,
            () -> service.login(new Credentials("viewer_test", "password123")));
    assertEquals(HttpStatus.UNAUTHORIZED, failure.getStatusCode());
    verifyNoInteractions(mongo);
  }

  @Test
  void loginCarriesVerifiedRoleAndDoesNotExposeHash() {
    when(users.findByUsername("mohamed"))
        .thenReturn(
            new Document("_id", "user1")
                .append("username", "mohamed")
                .append("passwordHash", passwords.encode("password123"))
                .append("role", "ANALYST")
                .append("registrationDate", new Date()));
    var result = service.login(new Credentials("Mohamed", "password123"));
    assertEquals("user1", result.account().id());
    assertEquals("ANALYST", tokens.verify(result.token()).role());
    assertEquals("user1", tokens.verify(result.token()).userId());
    verifyNoInteractions(mongo);
  }

  @SuppressWarnings("unchecked")
  @Test
  void wrongCurrentPasswordDoesNotModifyProfile() {
    var tx = mock(MutationRepository.Tx.class);
    when(tx.get("users", "user1"))
        .thenReturn(
            new Document("_id", "user1").append("passwordHash", passwords.encode("password123")));
    when(mongo.transaction(any()))
        .thenAnswer(
            invocation ->
                ((Function<MutationRepository.Tx, Object>) invocation.getArgument(0)).apply(tx));
    var failure =
        assertThrows(
            ResponseStatusException.class,
            () -> service.edit("user1", new AccountEdit("changed", "wrong-password", "")));
    assertEquals(HttpStatus.FORBIDDEN, failure.getStatusCode());
    verify(tx, never()).replace(any(), any());
  }
}
