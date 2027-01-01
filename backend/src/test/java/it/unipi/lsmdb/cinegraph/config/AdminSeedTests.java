package it.unipi.lsmdb.cinegraph.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Credentials;
import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository;
import it.unipi.lsmdb.cinegraph.repository.mongo.UserRepository;
import it.unipi.lsmdb.cinegraph.service.AccountService;
import it.unipi.lsmdb.cinegraph.service.SyncService;
import it.unipi.lsmdb.cinegraph.service.TokenService;
import java.util.function.Function;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

class AdminSeedTests {

    @SuppressWarnings("unchecked")
    private static AccountService realAccountService(MutationRepository.Tx tx, SyncService sync) {
        MutationRepository mongo = mock(MutationRepository.class);
        when(mongo.transaction(any()))
                .thenAnswer(inv -> ((Function<MutationRepository.Tx, Object>) inv.getArgument(0)).apply(tx));
        return new AccountService(
                mock(UserRepository.class),
                mongo,
                sync,
                new BCryptPasswordEncoder(4),
                new TokenService("test-secret-with-at-least-thirty-two-bytes!"));
    }

    @Test
    void skipsCleanlyWhenBothCredentialsAreBlank() {
        AccountService accounts = mock(AccountService.class);

        AdminSeed.runSeed(accounts, "", "");
        AdminSeed.runSeed(accounts, "   ", "   ");
        AdminSeed.runSeed(accounts, null, null);

        verifyNoInteractions(accounts);
    }

    @Test
    void failsClearlyWhenOnlyOneCredentialIsProvided() {
        AccountService accounts = mock(AccountService.class);

        IllegalStateException missingPassword = assertThrows(
                IllegalStateException.class,
                () -> AdminSeed.runSeed(accounts, "admin_user", ""));
        assertTrue(missingPassword.getMessage().contains("ADMIN_USERNAME"));

        IllegalStateException missingUsername = assertThrows(
                IllegalStateException.class,
                () -> AdminSeed.runSeed(accounts, " ", "VerySecretPassword123!"));
        assertFalse(missingUsername.getMessage().contains("VerySecretPassword123!"));

        verifyNoInteractions(accounts);
    }

    @Test
    void createsNewAdminAndIsIdempotentWhenExistingAccountIsAlreadyAdmin() {
        MutationRepository.Tx tx = mock(MutationRepository.Tx.class);
        SyncService sync = mock(SyncService.class);
        AccountService accounts = realAccountService(tx, sync);

        // First run: username does not exist yet -> inserts ADMIN and enqueues USER event.
        when(tx.find(eq("users"), any())).thenReturn(null);
        when(tx.enqueue(eq("USER"), any())).thenReturn(1L);
        when(sync.pendingAfter(1L)).thenReturn(false);

        AdminSeed.runSeed(accounts, "root_admin", "StrongAdminPass1!");

        verify(tx).insert(
                eq("users"),
                argThat(doc -> "root_admin".equals(doc.getString("username"))
                        && "ADMIN".equals(doc.getString("role"))));
        verify(tx).enqueue(eq("USER"), any());

        // Second run: existing ADMIN account -> idempotent no-op.
        MutationRepository.Tx tx2 = mock(MutationRepository.Tx.class);
        SyncService sync2 = mock(SyncService.class);
        AccountService accounts2 = realAccountService(tx2, sync2);
        when(tx2.find(eq("users"), any()))
                .thenReturn(new Document("_id", "admin-1").append("username", "root_admin").append("role", "ADMIN"));

        AdminSeed.runSeed(accounts2, "root_admin", "StrongAdminPass1!");

        verify(tx2, never()).insert(any(), any());
        verify(tx2, never()).replace(any(), any());
        verify(tx2, never()).enqueue(any(), any());
    }

    @Test
    void logsWarningAndSkipsOnNonAdmin409ConflictWithoutPromotingOrLeakingPassword() {
        MutationRepository.Tx tx = mock(MutationRepository.Tx.class);
        SyncService sync = mock(SyncService.class);
        AccountService accounts = realAccountService(tx, sync);
        when(tx.find(eq("users"), any()))
                .thenReturn(new Document("_id", "user-1").append("username", "alice").append("role", "USER"));

        Logger logger = (Logger) LoggerFactory.getLogger(AdminSeed.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            AdminSeed.runSeed(accounts, "alice", "NeverLogThisSecret99!");
        } finally {
            logger.detachAppender(appender);
        }

        verify(tx, never()).insert(any(), any());
        verify(tx, never()).replace(any(), any());
        verify(tx, never()).enqueue(any(), any());

        assertEquals(1, appender.list.size());
        ILoggingEvent event = appender.list.getFirst();
        assertEquals(Level.WARN, event.getLevel());
        assertTrue(event.getFormattedMessage().contains("alice"));
        assertFalse(event.getFormattedMessage().contains("NeverLogThisSecret99!"));
    }

    @Test
    void propagatesNonConflictHttpErrorsInvalidCredentialsAndDatabaseFailures() {
        AccountService accounts = mock(AccountService.class);

        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "db down"))
                .when(accounts).seedAdmin(new Credentials("admin1", "ValidPassword1!"));
        assertThrows(
                ResponseStatusException.class,
                () -> AdminSeed.runSeed(accounts, "admin1", "ValidPassword1!"));

        doThrow(new IllegalArgumentException("Password must contain 8–72 UTF-8 bytes"))
                .when(accounts).seedAdmin(new Credentials("admin2", "short"));
        assertThrows(
                IllegalArgumentException.class,
                () -> AdminSeed.runSeed(accounts, "admin2", "short"));

        doThrow(new RuntimeException("Mongo replica set unavailable"))
                .when(accounts).seedAdmin(new Credentials("admin3", "ValidPassword1!"));
        assertThrows(
                RuntimeException.class,
                () -> AdminSeed.runSeed(accounts, "admin3", "ValidPassword1!"));
    }

    @Test
    void prodProfileRejectsMissingBlankOrWeakJwtSecretsAndAcceptsValid32ByteSecrets() {
        AccountService accounts = mock(AccountService.class);
        ApplicationContextRunner runner = new ApplicationContextRunner()
                // Explicit test values must not inherit deployment credentials from CI or the shell.
                .withInitializer(context -> {
                    context.getEnvironment().getPropertySources().remove("systemEnvironment");
                    context.getEnvironment().getPropertySources().remove("systemProperties");
                })
                .withUserConfiguration(AdminSeed.class)
                .withBean(AccountService.class, () -> accounts);

        // Missing secret in prod -> context fails to start.
        runner.withPropertyValues("spring.profiles.active=prod").run(ctx -> {
            assertNotNull(ctx.getStartupFailure());
            assertTrue(hasCause(ctx.getStartupFailure(), IllegalStateException.class));
        });

        // Blank / whitespace-only secret (even >= 32 spaces) -> rejected in prod.
        runner.withPropertyValues(
                "spring.profiles.active=prod",
                "cinegraph.jwt.secret=" + " ".repeat(40)).run(ctx -> {
            assertNotNull(ctx.getStartupFailure());
            assertTrue(hasCause(ctx.getStartupFailure(), IllegalStateException.class));
        });

        // 31 UTF-8 bytes -> rejected in prod.
        runner.withPropertyValues(
                "spring.profiles.active=prod",
                "cinegraph.jwt.secret=" + "a".repeat(31)).run(ctx -> {
            assertNotNull(ctx.getStartupFailure());
            assertTrue(hasCause(ctx.getStartupFailure(), IllegalStateException.class));
        });

        // Exact 32 UTF-8 ASCII bytes -> accepted in prod.
        runner.withPropertyValues(
                "spring.profiles.active=prod",
                "cinegraph.jwt.secret=" + "a".repeat(32)).run(ctx -> {
            assertEquals(null, ctx.getStartupFailure());
            assertTrue(ctx.containsBean("verifyProductionSecret"));
        });

        // Multi-byte UTF-8 secret totaling 32 bytes (16 x 2-byte 'é') -> accepted in prod.
        runner.withPropertyValues(
                "spring.profiles.active=prod",
                "cinegraph.jwt.secret=" + "é".repeat(16)).run(ctx -> {
            assertEquals(null, ctx.getStartupFailure());
            assertTrue(ctx.containsBean("verifyProductionSecret"));
        });

        // Dev profile allows blank secret without activating verifyProductionSecret.
        runner.withPropertyValues("spring.profiles.active=dev").run(ctx -> {
            assertEquals(null, ctx.getStartupFailure());
            assertFalse(ctx.containsBean("verifyProductionSecret"));
            assertTrue(ctx.containsBean("seedAdmin"));
        });
    }

    private static boolean hasCause(Throwable throwable, Class<? extends Throwable> expected) {
        for (Throwable cursor = throwable; cursor != null; cursor = cursor.getCause()) {
            if (expected.isInstance(cursor)) {
                return true;
            }
        }
        return false;
    }
}
