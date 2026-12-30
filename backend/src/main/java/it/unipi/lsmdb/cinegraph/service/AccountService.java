package it.unipi.lsmdb.cinegraph.service;

import static com.mongodb.client.model.Filters.eq;

import it.unipi.lsmdb.cinegraph.dto.AccountDtos.*;
import it.unipi.lsmdb.cinegraph.exception.NotFoundException;
import it.unipi.lsmdb.cinegraph.repository.mongo.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.bson.Document;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountService {
  private final UserRepository users;
  private final MutationRepository mongo;
  private final SyncService sync;
  private final BCryptPasswordEncoder passwords;
  private final TokenService tokens;

  public AccountService(
      UserRepository users,
      MutationRepository mongo,
      SyncService sync,
      BCryptPasswordEncoder passwords,
      TokenService tokens) {
    this.users = users;
    this.mongo = mongo;
    this.sync = sync;
    this.passwords = passwords;
    this.tokens = tokens;
  }

  static String username(String value) {
    if (value == null || !value.matches("[A-Za-z0-9_.-]{3,48}"))
      throw new IllegalArgumentException(
          "Username must contain 3–48 letters, digits, dots, underscores or hyphens");
    return value.toLowerCase(Locale.ROOT);
  }

  static void password(String value) {
    if (value == null
        || value.getBytes(StandardCharsets.UTF_8).length < 8
        || value.getBytes(StandardCharsets.UTF_8).length > 72)
      throw new IllegalArgumentException("Password must contain 8–72 UTF-8 bytes");
  }

  static Account dto(Document user) {
    return new Account(
        user.getString("_id"),
        user.getString("username"),
        user.getString("role"),
        user.getDate("registrationDate").toInstant());
  }

  public Account me(String id) {
    Document user = users.findById(id);
    if (user == null || "!".equals(user.getString("passwordHash")))
      throw new NotFoundException("User not found");
    return dto(user);
  }

  public Auth register(Credentials credentials) {
    return create(credentials, "USER", false);
  }

  public void seedAdmin(Credentials credentials) {
    create(credentials, "ADMIN", true);
  }

  private Auth create(Credentials credentials, String role, boolean seed) {
    String name = username(credentials.username());
    password(credentials.password());
    String id = UUID.randomUUID().toString();
    Document user =
        new Document("_id", id)
            .append("username", name)
            .append("passwordHash", passwords.encode(credentials.password()))
            .append("role", role)
            .append("registrationDate", new Date());
    Long sequence =
        mongo.transaction(
            tx -> {
              Document existing = tx.find("users", eq("username", name));
              if (existing != null) {
                if (seed && "ADMIN".equals(existing.getString("role"))) return null;
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already in use");
              }
              tx.insert("users", user);
              return tx.enqueue("USER", new Document("id", id));
            });
    if (sequence == null) return null;
    return new Auth(tokens.issue(id, role), dto(user), sync.pendingAfter(sequence));
  }

  public Auth login(Credentials credentials) {
    if (credentials.username() == null
        || credentials.password() == null
        || credentials.password().getBytes(StandardCharsets.UTF_8).length > 72)
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
    Document user = users.findByUsername(credentials.username().toLowerCase(Locale.ROOT));
    if (user == null
        || "!".equals(user.getString("passwordHash"))
        || !passwords.matches(credentials.password(), user.getString("passwordHash")))
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
    return new Auth(tokens.issue(user.getString("_id"), user.getString("role")), dto(user), false);
  }

  public Account edit(String id, AccountEdit request) {
    return dto(
        mongo.transaction(
            tx -> {
              Document user = tx.get("users", id);
              if (user == null || "!".equals(user.getString("passwordHash")))
                throw new NotFoundException("User not found");
              if (request.currentPassword() == null
                  || request.currentPassword().getBytes(StandardCharsets.UTF_8).length > 72
                  || !passwords.matches(request.currentPassword(), user.getString("passwordHash")))
                throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Current password is incorrect");
              if (request.username() != null && !request.username().isBlank())
                user.put("username", username(request.username()));
              if (request.password() != null && !request.password().isBlank()) {
                password(request.password());
                user.put("passwordHash", passwords.encode(request.password()));
              }
              tx.replace("users", user);
              return user;
            }));
  }

  public Mutation delete(String id) {
    long event =
        mongo.transaction(
            tx -> {
              Document user = tx.get("users", id);
              if (user == null || "!".equals(user.getString("passwordHash")))
                throw new NotFoundException("User not found");
              if ("ADMIN".equals(user.getString("role")))
                throw new IllegalArgumentException(
                    "Admin accounts must not be deleted through this endpoint");
              for (Document rating : tx.list("ratings", eq("userId", id)))
                RatingService.removeInTransaction(tx, rating);
              tx.delete("users", id);
              return tx.enqueue("USER", new Document("id", id));
            });
    return new Mutation(sync.pendingAfter(event));
  }

  public Account role(String id, String role) {
    if (role == null || !List.of("USER", "ANALYST").contains(role))
      throw new IllegalArgumentException("Role must be USER or ANALYST");
    return dto(
        mongo.transaction(
            tx -> {
              Document user = tx.get("users", id);
              if (user == null || "!".equals(user.getString("passwordHash")))
                throw new NotFoundException("User not found");
              if ("ADMIN".equals(user.getString("role"))
                  || "!".equals(user.getString("passwordHash")))
                throw new IllegalArgumentException(
                    "Cannot change an admin or inactive imported account");
              user.put("role", role);
              tx.replace("users", user);
              return user;
            }));
  }
}
