package it.unipi.lsmdb.cinegraph.dto;

import java.time.Instant;
import java.util.List;

public final class AccountDtos {
  private AccountDtos() {}

  public record Credentials(String username, String password) {}

  public record Account(String id, String username, String role, Instant registrationDate) {}

  public record Auth(String token, Account account, boolean graphPending) {}

  public record AccountEdit(String username, String currentPassword, String password) {}

  public record RatingInput(Double rating) {}

  public record Rating(
      String id, int movieId, String title, List<String> genres, double rating, Instant ratedAt) {}

  public record Mutation(boolean graphPending) {}

  public record RatingResult(Rating rating, boolean graphPending) {}
}
