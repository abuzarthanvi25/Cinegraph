package it.unipi.lsmdb.cinegraph.service;

import static org.junit.jupiter.api.Assertions.*;

import org.bson.Document;
import org.junit.jupiter.api.Test;

class DomainRulesTests {
  @Test
  void halfStarAndPaginationValidation() {
    assertEquals(4.5, Inputs.rating(4.5));
    assertThrows(IllegalArgumentException.class, () -> Inputs.rating(4.3));
    assertThrows(IllegalArgumentException.class, () -> Inputs.rating(Double.NaN));
    assertEquals(40, Inputs.skip(2, 20));
    assertThrows(IllegalArgumentException.class, () -> Inputs.skip(0, 101));
  }

  @Test
  void statsInsertReplaceAndDelete() {
    Document original = new Document("count", 2L).append("sum", 9d).append("avg", 4.5);
    var added = RatingService.adjustedStats(original, 1, 3);
    assertEquals(3L, added.getLong("count"));
    assertEquals(4d, added.getDouble("avg"));
    var changed = RatingService.adjustedStats(added, 0, 2);
    assertEquals(14d, changed.getDouble("sum"));
    assertEquals(14d / 3, changed.getDouble("avg"));
    assertEquals(original, RatingService.adjustedStats(changed, -1, -5));
    assertNull(
        RatingService.adjustedStats(new Document("count", 1L).append("sum", 5d), -1, -5)
            .get("avg"));
  }

  @Test
  void tokenTamperingIsRejected() {
    var tokens = new TokenService("test-secret-at-least-thirty-two-bytes");
    String token = tokens.issue("test-user", "USER");
    assertEquals("test-user", tokens.verify(token).userId());
    String[] parts = token.split("\\.");
    assertThrows(
        IllegalArgumentException.class, () -> tokens.verify(parts[0] + ".e30." + parts[2]));
    assertThrows(IllegalArgumentException.class, () -> tokens.verify("a.b.c"));
  }

  @Test
  void accountValidation() {
    assertEquals("mohamed", AccountService.username("Mohamed"));
    assertThrows(IllegalArgumentException.class, () -> AccountService.username("a"));
    assertThrows(IllegalArgumentException.class, () -> AccountService.password("short"));
    AccountService.password("long-enough-password");
  }
}
