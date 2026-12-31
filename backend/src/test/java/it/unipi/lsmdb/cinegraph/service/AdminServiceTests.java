package it.unipi.lsmdb.cinegraph.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Mutation;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.Credit;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.Health;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.MovieInput;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.MovieResult;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.PersonInput;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.PersonResult;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.Refresh;
import it.unipi.lsmdb.cinegraph.exception.NotFoundException;
import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository;
import it.unipi.lsmdb.cinegraph.repository.neo4j.GraphSyncRepository;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.zip.GZIPOutputStream;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AdminServiceTests {

    private MutationRepository mongo;
    private MutationRepository.Tx tx;
    private GraphSyncRepository graph;
    private SyncService sync;
    private RatingCascadeService cascades;
    private AdminService service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setup() {
        mongo = mock(MutationRepository.class);
        tx = mock(MutationRepository.Tx.class);
        graph = mock(GraphSyncRepository.class);
        sync = mock(SyncService.class);
        cascades = mock(RatingCascadeService.class);
        service = new AdminService(mongo, graph, sync, cascades, "");
        when(mongo.transaction(any()))
                .thenAnswer(invocation ->
                        ((Function<MutationRepository.Tx, Object>) invocation.getArgument(0)).apply(tx));
    }

    private static Document movieDoc(int id, String title, List<String> genres, Document ratingStats) {
        return new Document("_id", id)
                .append("title", title)
                .append("releaseYear", 2020)
                .append("runtimeMinutes", 110)
                .append("genres", genres)
                .append("imdbId", "tt1234567")
                .append("imdbRating", 7.8)
                .append("imdbVotes", 1500L)
                .append("ratingStats", ratingStats)
                .append("movieRoles", List.of(
                        new Document("personId", "nm0000001")
                                .append("name", "Ana Rossi")
                                .append("roleType", "ACTOR")));
    }

    private static Document stats(long count, double sum, Double avg) {
        return new Document("count", count).append("sum", sum).append("avg", avg);
    }

    private static Document personDoc(String id, String name, Integer birthYear, Integer deathYear) {
        return new Document("_id", id)
                .append("name", name)
                .append("birthYear", birthYear)
                .append("deathYear", deathYear)
                .append("knownFor", List.of());
    }

    @Test
    void createMovieValidatesDedupesGenresEmbedsRolesAndEnqueuesOutbox() {
        when(tx.nextMovieId()).thenReturn(101);
        when(tx.get("people", "nm0000001")).thenReturn(personDoc("nm0000001", "Ana Rossi", 1980, null));
        when(tx.enqueue(eq("MOVIE"), any())).thenReturn(12L);
        when(sync.pendingAfter(12L)).thenReturn(true);

        MovieInput input = new MovieInput(
                "  Glasshouse Summer  ",
                2024,
                108,
                List.of("Drama", "Action", "Drama"),
                "tt5512840",
                8.1,
                250L,
                List.of(new Credit("nm0000001", "ACTOR")));

        MovieResult result = service.saveMovie(null, input);

        assertEquals(101, result.movie().id());
        assertEquals("Glasshouse Summer", result.movie().title());
        assertEquals(List.of("Action", "Drama"), result.movie().genres());
        assertEquals(0L, result.movie().ratingStats().count());
        assertNull(result.movie().ratingStats().avg());
        assertEquals(1, result.movie().movieRoles().size());
        assertEquals("Ana Rossi", result.movie().movieRoles().getFirst().name());
        assertTrue(result.graphPending());

        verify(tx).insert(eq("movies"), argThat(doc -> doc.getInteger("_id") == 101));
        verify(tx).enqueue(eq("MOVIE"), argThat(keys -> keys.getInteger("id") == 101));
        verify(tx, never()).updateMany(eq("ratings"), any(), any());
    }

    @Test
    void createMovieRejectsInvalidFieldsDuplicateRolesAndMissingPeople() {
        assertThrows(IllegalArgumentException.class, () -> service.saveMovie(null, null));
        assertThrows(IllegalArgumentException.class, () -> service.saveMovie(null,
                new MovieInput(" ", 2020, 100, List.of(), null, null, null, List.of())));
        assertThrows(IllegalArgumentException.class, () -> service.saveMovie(null,
                new MovieInput("Ok", 1799, 100, List.of(), null, null, null, List.of())));
        assertThrows(IllegalArgumentException.class, () -> service.saveMovie(null,
                new MovieInput("Ok", 2020, 0, List.of(), null, null, null, List.of())));
        assertThrows(IllegalArgumentException.class, () -> service.saveMovie(null,
                new MovieInput("Ok", 2020, 100, List.of(), "bad-id", null, null, List.of())));
        assertThrows(IllegalArgumentException.class, () -> service.saveMovie(null,
                new MovieInput("Ok", 2020, 100, List.of(), null, 10.5, null, List.of())));
        assertThrows(IllegalArgumentException.class, () -> service.saveMovie(null,
                new MovieInput("Ok", 2020, 100, List.of(), null, null, -1L, List.of())));
        assertThrows(IllegalArgumentException.class, () -> service.saveMovie(null,
                new MovieInput("Ok", 2020, 100, List.of(), null, null, null,
                        List.of(new Credit("nm0000001", "PRODUCER")))));
        when(tx.get("people", "nm0000001")).thenReturn(personDoc("nm0000001", "Ana Rossi", 1980, null));
        assertThrows(IllegalArgumentException.class, () -> service.saveMovie(null,
                new MovieInput("Ok", 2020, 100, List.of(), null, null, null,
                        List.of(new Credit("nm0000001", "ACTOR"), new Credit("nm0000001", "ACTOR")))));

        when(tx.get("people", "nm9999999")).thenReturn(null);
        assertThrows(NotFoundException.class, () -> service.saveMovie(null,
                new MovieInput("Ok", 2020, 100, List.of(), null, null, null,
                        List.of(new Credit("nm9999999", "ACTOR")))));

        verify(tx, never()).insert(any(), any());
        verify(tx, never()).enqueue(any(), any());
    }

    @Test
    void editMovieAllowsMetadataOnlyChangesOnHeavilyRatedMovieWithoutTouchingRatings() {
        Document existing = movieDoc(42, "Night Train", List.of("Drama", "Thriller"), stats(50_000L, 180_000.0, 3.6));
        when(tx.get("movies", 42)).thenReturn(existing);
        when(tx.get("people", "nm0000001")).thenReturn(personDoc("nm0000001", "Ana Rossi", 1980, null));
        when(tx.enqueue(eq("MOVIE"), any())).thenReturn(20L);
        when(sync.pendingAfter(20L)).thenReturn(false);

        MovieInput input = new MovieInput(
                "Night Train",
                2021,
                118,
                List.of("Thriller", "Drama"),
                "tt1234567",
                7.9,
                2000L,
                List.of(new Credit("nm0000001", "ACTOR")));

        MovieResult result = service.saveMovie(42, input);

        assertEquals(42, result.movie().id());
        assertEquals(118, result.movie().runtimeMinutes());
        assertEquals(50_000L, result.movie().ratingStats().count());
        assertFalse(result.graphPending());

        verify(tx).replace(eq("movies"), argThat(doc -> doc.getInteger("runtimeMinutes") == 118));
        verify(tx, never()).find(eq("ratings"), any());
        verify(tx, never()).updateMany(eq("ratings"), any(), any());
        verify(tx, never()).updateMany(eq("people"), any(), any(), any());
        verify(tx).updateMany(eq("people"), any(), any());
        verify(tx).enqueue(eq("MOVIE"), argThat(keys -> keys.getInteger("id") == 42));
    }

    @Test
    void editMovieAllowsTitleAndGenreChangeOnVerifiedUnratedMovie() {
        Document existing = movieDoc(42, "Old Title", List.of("Drama"), stats(0L, 0.0, null));
        when(tx.get("movies", 42)).thenReturn(existing);
        when(tx.find(eq("ratings"), any())).thenReturn(null);
        when(tx.enqueue(eq("MOVIE"), any())).thenReturn(21L);
        when(sync.pendingAfter(21L)).thenReturn(false);

        MovieInput input = new MovieInput(
                "New Title",
                2020,
                110,
                List.of("Sci-Fi"),
                "tt1234567",
                7.8,
                1500L,
                List.of());

        MovieResult result = service.saveMovie(42, input);

        assertEquals("New Title", result.movie().title());
        assertEquals(List.of("Sci-Fi"), result.movie().genres());
        verify(tx).find(eq("ratings"), any());
        verify(tx).replace(eq("movies"), argThat(doc -> "New Title".equals(doc.getString("title"))));
        verify(tx).updateMany(eq("people"), any(), any(), any());
        verify(tx, never()).updateMany(eq("ratings"), any(), any());
        verify(tx).enqueue(eq("MOVIE"), argThat(keys -> keys.getInteger("id") == 42));
    }

    @Test
    void editMovieQueuesDurableSyncCascadeAndDrainsOnRatedMovie() {
        Document rated = movieDoc(42, "Night Train", List.of("Drama"), stats(5L, 20.0, 4.0));
        when(tx.get("movies", 42)).thenReturn(rated);
        when(tx.upsertMovieCascade(42, MutationRepository.ACTION_SYNC)).thenReturn("cascade:movie:42");
        when(tx.enqueue(eq("MOVIE"), any())).thenReturn(22L);
        when(sync.pendingAfter(22L)).thenReturn(false);

        MovieResult result = service.saveMovie(42, new MovieInput(
                "Renamed Train", 2020, 110, List.of("Comedy"), null, null, null, List.of()));

        assertEquals("Renamed Train", result.movie().title());
        assertEquals(List.of("Comedy"), result.movie().genres());
        assertFalse(result.graphPending());

        verify(tx).replace(eq("movies"), argThat(doc -> "Renamed Train".equals(doc.getString("title"))));
        verify(tx).upsertMovieCascade(42, MutationRepository.ACTION_SYNC);
        verify(tx).enqueue(eq("MOVIE"), argThat(keys -> keys.getInteger("id") == 42));
        verify(tx, never()).updateMany(eq("ratings"), any(), any());
        verify(cascades).drainTask("cascade:movie:42", RatingCascadeService.DEFAULT_INLINE_BATCH_BUDGET);
    }

    @Test
    void editMovieQueuesDurableCascadeWhenRatingStatsDriftedToZeroButRatingDocExists() {
        Document drifted = movieDoc(42, "Night Train", List.of("Drama"), stats(0L, 0.0, null));
        when(tx.get("movies", 42)).thenReturn(drifted);
        when(tx.find(eq("ratings"), any())).thenReturn(new Document("_id", "u1:42").append("movieId", 42));
        when(tx.upsertMovieCascade(42, MutationRepository.ACTION_SYNC)).thenReturn("cascade:movie:42");
        when(tx.enqueue(eq("MOVIE"), any())).thenReturn(23L);
        when(sync.pendingAfter(23L)).thenReturn(true);

        MovieResult result = service.saveMovie(42, new MovieInput(
                "Renamed Train", 2020, 110, List.of("Drama"), null, null, null, List.of()));

        assertEquals("Renamed Train", result.movie().title());
        assertTrue(result.graphPending());
        verify(tx).upsertMovieCascade(42, MutationRepository.ACTION_SYNC);
        verify(tx).enqueue(eq("MOVIE"), argThat(keys -> keys.getInteger("id") == 42));
        verify(cascades).drainTask("cascade:movie:42", RatingCascadeService.DEFAULT_INLINE_BATCH_BUDGET);
    }

    @Test
    void editMovieFailsClosedWhenRatingStatsMissingOrNegative() {
        Document missingStats = movieDoc(42, "Night Train", List.of("Drama"), null);
        when(tx.get("movies", 42)).thenReturn(missingStats);
        assertThrows(IllegalStateException.class, () -> service.saveMovie(42,
                new MovieInput("Renamed", 2020, 110, List.of("Drama"), null, null, null, List.of())));

        Document negativeStats = movieDoc(42, "Night Train", List.of("Drama"), stats(-1L, 0.0, null));
        when(tx.get("movies", 42)).thenReturn(negativeStats);
        assertThrows(IllegalStateException.class, () -> service.saveMovie(42,
                new MovieInput("Renamed", 2020, 110, List.of("Drama"), null, null, null, List.of())));

        verify(tx, never()).replace(any(), any());
        verify(tx, never()).enqueue(any(), any());
    }

    @Test
    void editMovieThrowsNotFoundWhenMovieMissing() {
        when(tx.get("movies", 404)).thenReturn(null);
        assertThrows(NotFoundException.class, () -> service.saveMovie(404,
                new MovieInput("Ghost", 2020, 100, List.of(), null, null, null, List.of())));
        verify(tx, never()).replace(any(), any());
    }

    @Test
    void deleteMovieRemovesMovieKnownForEnqueuesOutboxSchedulesAndDrainsDeleteCascade() {
        Document existing = movieDoc(42, "Night Train", List.of("Drama"), stats(50_000L, 180_000.0, 3.6));
        when(tx.get("movies", 42)).thenReturn(existing);
        when(tx.find(eq("pending_sync"), any())).thenReturn(null);
        when(tx.find(eq("ratings"), any())).thenReturn(new Document("_id", "u1:42").append("movieId", 42));
        when(tx.enqueue(eq("MOVIE"), any())).thenReturn(51L);
        when(tx.upsertMovieCascade(42, MutationRepository.ACTION_DELETE)).thenReturn("cascade:movie:42");
        when(sync.pendingAfter(51L)).thenReturn(true);

        Mutation result = service.deleteMovie(42);

        assertTrue(result.graphPending());
        verify(tx).delete("movies", 42);
        verify(tx).updateMany(eq("people"), any(), any());
        verify(tx).enqueue(eq("MOVIE"), argThat(keys -> keys.getInteger("id") == 42));
        verify(tx).upsertMovieCascade(42, MutationRepository.ACTION_DELETE);
        verify(tx, never()).deleteMany(any(), any());
        verify(cascades).drainTask("cascade:movie:42", RatingCascadeService.DEFAULT_INLINE_BATCH_BUDGET);
        verify(sync).pendingAfter(51L);
    }

    @Test
    void deleteMovieSkipsCascadeWhenUnratedAndNoActiveTask() {
        Document existing = movieDoc(42, "Quiet Film", List.of("Drama"), stats(0L, 0.0, null));
        when(tx.get("movies", 42)).thenReturn(existing);
        when(tx.find(eq("pending_sync"), any())).thenReturn(null);
        when(tx.find(eq("ratings"), any())).thenReturn(null);
        when(tx.enqueue(eq("MOVIE"), any())).thenReturn(52L);
        when(sync.pendingAfter(52L)).thenReturn(false);

        Mutation result = service.deleteMovie(42);

        assertFalse(result.graphPending());
        verify(tx).delete("movies", 42);
        verify(tx).updateMany(eq("people"), any(), any());
        verify(tx).enqueue(eq("MOVIE"), argThat(keys -> keys.getInteger("id") == 42));
        verify(tx, never()).upsertMovieCascade(eq(42), any());
        verify(tx, never()).deleteMany(any(), any());
        verifyNoInteractions(cascades);
        verify(sync).pendingAfter(52L);
    }

    @Test
    void deleteMovieSupersedesActiveSyncCascadeOnMovieDeletion() {
        Document existing = movieDoc(42, "Night Train", List.of("Drama"), stats(0L, 0.0, null));
        Document activeSync = new Document("_id", "cascade:movie:42")
                .append("kind", MutationRepository.CASCADE_KIND)
                .append("action", MutationRepository.ACTION_SYNC);
        when(tx.get("movies", 42)).thenReturn(existing);
        when(tx.find(eq("pending_sync"), any())).thenReturn(activeSync);
        when(tx.enqueue(eq("MOVIE"), any())).thenReturn(53L);
        when(tx.upsertMovieCascade(42, MutationRepository.ACTION_DELETE)).thenReturn("cascade:movie:42");
        when(sync.pendingAfter(53L)).thenReturn(false);

        Mutation result = service.deleteMovie(42);

        assertFalse(result.graphPending());
        verify(tx).delete("movies", 42);
        verify(tx).upsertMovieCascade(42, MutationRepository.ACTION_DELETE);
        verify(cascades).drainTask("cascade:movie:42", RatingCascadeService.DEFAULT_INLINE_BATCH_BUDGET);
    }

    @Test
    void deleteMovieIsNoOpWhenMovieMissingWithoutCascadeOrOrphans() {
        when(tx.get("movies", 404)).thenReturn(null);
        when(tx.find(eq("pending_sync"), any())).thenReturn(null);
        when(tx.find(eq("ratings"), any())).thenReturn(null);

        Mutation result = service.deleteMovie(404);

        assertFalse(result.graphPending());
        verify(tx, never()).delete(any(), any());
        verify(tx, never()).updateMany(any(), any(), any());
        verify(tx, never()).enqueue(any(), any());
        verify(tx, never()).upsertMovieCascade(eq(404), any());
        verifyNoInteractions(cascades, sync);
    }

    @Test
    void deleteMovieIdempotentRetryResumesUnfinishedDeleteCascadeWithoutReEnqueueing() {
        Document activeDelete = new Document("_id", "cascade:movie:42")
                .append("kind", MutationRepository.CASCADE_KIND)
                .append("action", MutationRepository.ACTION_DELETE);
        when(tx.get("movies", 42)).thenReturn(null);
        when(tx.find(eq("pending_sync"), any())).thenReturn(activeDelete);

        Mutation result = service.deleteMovie(42);

        assertFalse(result.graphPending());
        verify(tx, never()).delete(any(), any());
        verify(tx, never()).updateMany(any(), any(), any());
        verify(tx, never()).enqueue(any(), any());
        verify(tx, never()).upsertMovieCascade(eq(42), any());
        verifyNoInteractions(sync);
        verify(cascades).drainTask("cascade:movie:42", RatingCascadeService.DEFAULT_INLINE_BATCH_BUDGET);
    }

    @Test
    void deleteMovieIdempotentRetrySupersedesStaleSyncCascadeAndSchedulesOrphanCleanup() {
        Document staleSync = new Document("_id", "cascade:movie:42")
                .append("kind", MutationRepository.CASCADE_KIND)
                .append("action", MutationRepository.ACTION_SYNC);
        when(tx.get("movies", 42)).thenReturn(null);
        when(tx.find(eq("pending_sync"), any())).thenReturn(staleSync);
        when(tx.upsertMovieCascade(42, MutationRepository.ACTION_DELETE)).thenReturn("cascade:movie:42");

        Mutation staleResult = service.deleteMovie(42);
        assertFalse(staleResult.graphPending());
        verify(tx).upsertMovieCascade(42, MutationRepository.ACTION_DELETE);
        verify(cascades).drainTask("cascade:movie:42", RatingCascadeService.DEFAULT_INLINE_BATCH_BUDGET);

        when(tx.get("movies", 43)).thenReturn(null);
        when(tx.find(eq("pending_sync"), any())).thenReturn(null);
        when(tx.find(eq("ratings"), any())).thenReturn(new Document("_id", "u1:43").append("movieId", 43));
        when(tx.upsertMovieCascade(43, MutationRepository.ACTION_DELETE)).thenReturn("cascade:movie:43");

        Mutation orphanResult = service.deleteMovie(43);
        assertFalse(orphanResult.graphPending());
        verify(tx).upsertMovieCascade(43, MutationRepository.ACTION_DELETE);
        verify(cascades).drainTask("cascade:movie:43", RatingCascadeService.DEFAULT_INLINE_BATCH_BUDGET);
        verify(tx, never()).enqueue(any(), any());
        verifyNoInteractions(sync);
    }

    @Test
    void deleteMovieStillCompletesWhenPostCommitCascadeDrainFails() {
        Document existing = movieDoc(42, "Night Train", List.of("Drama"), stats(10L, 40.0, 4.0));
        when(tx.get("movies", 42)).thenReturn(existing);
        when(tx.find(eq("pending_sync"), any())).thenReturn(null);
        when(tx.find(eq("ratings"), any())).thenReturn(new Document("_id", "u1:42").append("movieId", 42));
        when(tx.enqueue(eq("MOVIE"), any())).thenReturn(55L);
        when(tx.upsertMovieCascade(42, MutationRepository.ACTION_DELETE)).thenReturn("cascade:movie:42");
        when(cascades.drainTask("cascade:movie:42", RatingCascadeService.DEFAULT_INLINE_BATCH_BUDGET))
                .thenThrow(new RuntimeException("transient primary stall"));
        when(sync.pendingAfter(55L)).thenReturn(true);

        Mutation result = service.deleteMovie(42);

        assertTrue(result.graphPending());
        verify(sync).pendingAfter(55L);
    }

    @Test
    void editPersonAllowsLifespanEditsAndUncreditedRenames() {
        Document existing = personDoc("nm0000001", "Ana Rossi", 1980, null);
        when(tx.get("people", "nm0000001")).thenReturn(existing);
        when(tx.enqueue(eq("PERSON"), any())).thenReturn(31L);
        when(sync.pendingAfter(31L)).thenReturn(false);

        PersonResult lifespanOnly = service.editPerson("nm0000001", new PersonInput("Ana Rossi", 1981, 2024));
        assertEquals(1981, lifespanOnly.person().birthYear());
        assertEquals(2024, lifespanOnly.person().deathYear());
        verify(tx, never()).find(eq("movies"), any());

        when(tx.find(eq("movies"), any())).thenReturn(null);
        PersonResult renamed = service.editPerson("nm0000001", new PersonInput("Anna Rossi", 1981, null));
        assertEquals("Anna Rossi", renamed.person().name());
        verify(tx).find(eq("movies"), any());
        verify(tx, never()).list(any(), any());
        verify(tx, never()).updateMany(eq("movies"), any(), any(), any());
    }

    @Test
    void editPersonQueuesDurablePersonCascadeAndDrainsForCreditedPerson() {
        Document existing = personDoc("nm0000001", "Ana Rossi", 1980, null);
        when(tx.get("people", "nm0000001")).thenReturn(existing);
        when(tx.find(eq("movies"), any())).thenReturn(new Document("_id", 42));
        when(tx.upsertPersonCascade("nm0000001")).thenReturn("cascade:person:nm0000001");
        when(tx.enqueue(eq("PERSON"), any())).thenReturn(32L);
        when(sync.pendingAfter(32L)).thenReturn(false);

        PersonResult result = service.editPerson("nm0000001", new PersonInput("Anna Rossi", 1980, null));

        assertEquals("Anna Rossi", result.person().name());
        assertFalse(result.graphPending());
        verify(tx, never()).list(any(), any());
        verify(tx).replace(eq("people"), argThat(doc -> "Anna Rossi".equals(doc.getString("name"))));
        verify(tx).upsertPersonCascade("nm0000001");
        verify(tx).enqueue(eq("PERSON"), argThat(keys -> "nm0000001".equals(keys.getString("id"))));
        verify(cascades).drainTask("cascade:person:nm0000001", RatingCascadeService.DEFAULT_INLINE_BATCH_BUDGET);
    }

    @Test
    void postCommitCascadeDrainFailureDoesNotFailAlreadyCommittedAdminMutation() {
        Document rated = movieDoc(42, "Night Train", List.of("Drama"), stats(10L, 40.0, 4.0));
        when(tx.get("movies", 42)).thenReturn(rated);
        when(tx.upsertMovieCascade(42, MutationRepository.ACTION_SYNC)).thenReturn("cascade:movie:42");
        when(tx.enqueue(eq("MOVIE"), any())).thenReturn(40L);
        when(sync.pendingAfter(40L)).thenReturn(false);
        when(cascades.drainTask("cascade:movie:42", RatingCascadeService.DEFAULT_INLINE_BATCH_BUDGET))
                .thenThrow(new RuntimeException("transient primary stall"));

        MovieResult result = service.saveMovie(42, new MovieInput(
                "Night Train II", 2020, 110, List.of("Drama"), null, null, null, List.of()));

        assertEquals("Night Train II", result.movie().title());
        assertFalse(result.graphPending());
        verify(sync).pendingAfter(40L);
    }

    @Test
    void editPersonValidatesInputsAndMissingPerson() {
        assertThrows(IllegalArgumentException.class, () -> service.editPerson("nm0000001", null));
        assertThrows(IllegalArgumentException.class, () -> service.editPerson(" ", new PersonInput("Name", null, null)));
        assertThrows(IllegalArgumentException.class, () -> service.editPerson("nm0000001", new PersonInput(" ", null, null)));
        assertThrows(IllegalArgumentException.class, () -> service.editPerson("nm0000001", new PersonInput("Ana", 1700, null)));
        assertThrows(IllegalArgumentException.class, () -> service.editPerson("nm0000001", new PersonInput("Ana", 1980, 1970)));

        when(tx.get("people", "nm404")).thenReturn(null);
        assertThrows(NotFoundException.class, () -> service.editPerson("nm404", new PersonInput("Ana", 1980, null)));
        verify(tx, never()).replace(any(), any());
    }

    @Test
    void refreshImdbProcessesTsvGzipAndThousandRowBatches(@TempDir Path dir) throws IOException {
        Path tsv = dir.resolve("title.ratings.tsv");
        StringBuilder content = new StringBuilder("tconst\taverageRating\tnumVotes\n");
        for (int i = 1; i <= 1005; i++) {
            content.append(String.format("tt%07d\t7.5\t%d%n", i, i * 10));
        }
        Files.writeString(tsv, content.toString(), StandardCharsets.UTF_8);

        List<Integer> batchSizes = new ArrayList<>();
        when(mongo.refreshImdb(any())).thenAnswer(invocation -> {
            List<?> rows = invocation.getArgument(0);
            batchSizes.add(rows.size());
            return (long) rows.size();
        });

        AdminService tsvService = new AdminService(mongo, graph, sync, cascades, tsv.toString());
        Refresh refresh = tsvService.refreshImdb();

        assertEquals(1005L, refresh.sourceRows());
        assertEquals(1005L, refresh.modifiedMovies());
        assertEquals(List.of(1000, 5), batchSizes);

        Path gz = dir.resolve("title.ratings.tsv.gz");
        try (var out = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(gz)), StandardCharsets.UTF_8)) {
            out.write("tconst\taverageRating\tnumVotes\n");
            out.write("tt0114709\t8.3\t1050000\n");
        }
        AdminService gzService = new AdminService(mongo, graph, sync, cascades, gz.toString());
        Refresh gzRefresh = gzService.refreshImdb();
        assertEquals(1L, gzRefresh.sourceRows());
        assertEquals(1L, gzRefresh.modifiedMovies());
    }

    @Test
    void refreshImdbRejectsBlankMissingBadHeaderAndMalformedRowsWithoutPartialWrites(@TempDir Path dir)
            throws IOException {
        assertThrows(IllegalArgumentException.class, () -> service.refreshImdb());

        AdminService missing = new AdminService(mongo, graph, sync, cascades, dir.resolve("missing.tsv").toString());
        assertThrows(IllegalArgumentException.class, missing::refreshImdb);

        Path badHeader = dir.resolve("bad-header.tsv");
        Files.writeString(badHeader, "id\trating\tvotes\ntt0114709\t8.3\t100\n", StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class,
                () -> new AdminService(mongo, graph, sync, cascades, badHeader.toString()).refreshImdb());

        // Malformed row past the 1,000-row batch boundary must fail in Pass 1 with ZERO DB writes.
        Path malformedLate = dir.resolve("malformed-late.tsv");
        StringBuilder content = new StringBuilder("tconst\taverageRating\tnumVotes\n");
        for (int i = 1; i <= 1002; i++) {
            content.append(String.format("tt%07d\t7.0\t100%n", i));
        }
        content.append("tt9999999\t11.5\t100\n");
        Files.writeString(malformedLate, content.toString(), StandardCharsets.UTF_8);

        assertThrows(IllegalArgumentException.class,
                () -> new AdminService(mongo, graph, sync, cascades, malformedLate.toString()).refreshImdb());

        verify(mongo, never()).refreshImdb(any());
    }

    @Test
    void healthReportsBothStoresZeroCountersAndIndependentOutages() {
        Document hello = new Document("primary", "mongo1:27017")
                .append("hosts", List.of("mongo1:27017", "mongo2:27018", "mongo3:27019"));
        when(mongo.mongoHealth()).thenReturn(hello);
        when(mongo.backlog()).thenReturn(0L);
        when(mongo.parkedCount()).thenReturn(0L);
        when(cascades.pendingCount()).thenReturn(0L);
        when(graph.ping()).thenReturn(true);

        Health allUpZero = service.health();
        assertTrue(allUpZero.mongo());
        assertTrue(allUpZero.neo4j());
        assertEquals("mongo1:27017", allUpZero.primary());
        assertEquals(3, allUpZero.members().size());
        assertEquals(0L, allUpZero.pendingSync());
        assertEquals(0L, allUpZero.parkedSync());
        assertEquals(0L, allUpZero.pendingCascades());

        when(mongo.backlog()).thenReturn(7L);
        when(mongo.parkedCount()).thenReturn(2L);
        when(cascades.pendingCount()).thenReturn(3L);
        when(graph.ping()).thenThrow(new RuntimeException("Neo4j down"));
        Health neoDown = service.health();
        assertTrue(neoDown.mongo());
        assertFalse(neoDown.neo4j());
        assertEquals(7L, neoDown.pendingSync());
        assertEquals(2L, neoDown.parkedSync());
        assertEquals(3L, neoDown.pendingCascades());

        // Mid-probe Mongo failure must leave mongo=false and all counters strictly null (never 0).
        when(mongo.parkedCount()).thenThrow(new RuntimeException("Primary stepped down"));
        doReturn(true).when(graph).ping();
        Health mongoDown = service.health();
        assertFalse(mongoDown.mongo());
        assertTrue(mongoDown.neo4j());
        assertNull(mongoDown.primary());
        assertEquals(List.of(), mongoDown.members());
        assertNull(mongoDown.pendingSync());
        assertNull(mongoDown.parkedSync());
        assertNull(mongoDown.pendingCascades());

        verify(mongo, times(3)).mongoHealth();
    }
}
