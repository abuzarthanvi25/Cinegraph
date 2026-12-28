package it.unipi.lsmdb.cinegraph.controller;

import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.MovieFilter;
import it.unipi.lsmdb.cinegraph.repository.mongo.CatalogueRepository;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class CatalogueControllerTests {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private CatalogueRepository repository;

    private static Document movieDoc() {
        return new Document("_id", 1)
                .append("title", "Toy Story")
                .append("releaseYear", 1995)
                .append("genres", List.of("Animation"))
                .append("ratingStats", new Document("count", 2).append("sum", 9.0).append("avg", 4.5));
    }

    @Test
    void listsMoviesWithQueryParameters() throws Exception {
        MovieFilter expected = new MovieFilter("toy", "Animation", 1990, 2000, 5, null, "title");
        when(repository.findMovies(expected, 20, 10)).thenReturn(List.of(movieDoc()));

        mvc.perform(get("/api/movies")
                        .param("q", "toy")
                        .param("genre", "Animation")
                        .param("yearFrom", "1990")
                        .param("yearTo", "2000")
                        .param("minRatings", "5")
                        .param("sort", "title")
                        .param("page", "2")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].ratingStats.avg").value(4.5))
                .andExpect(jsonPath("$[0].movieRoles").isEmpty());
    }

    @Test
    void usesDefaultsWhenNoParametersGiven() throws Exception {
        mvc.perform(get("/api/movies")).andExpect(status().isOk());

        verify(repository).findMovies(new MovieFilter(null, null, null, null, 0, null, "popular"), 0, 20);
    }

    @Test
    void returnsMovieAndPersonById() throws Exception {
        when(repository.findMovie(1)).thenReturn(movieDoc());
        when(repository.findPerson("nm1")).thenReturn(new Document("_id", "nm1").append("name", "Person One"));

        mvc.perform(get("/api/movies/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Toy Story"));
        mvc.perform(get("/api/people/nm1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Person One"))
                .andExpect(jsonPath("$.knownFor").isEmpty());
    }

    @Test
    void listsPeople() throws Exception {
        when(repository.findPeople(isNull(), anyInt(), anyInt()))
                .thenReturn(List.of(new Document("_id", "nm1").append("name", "Person One")));

        mvc.perform(get("/api/people"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("nm1"));
    }

    @Test
    void unknownIdsReturn404Json() throws Exception {
        mvc.perform(get("/api/movies/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("Movie not found"));
        mvc.perform(get("/api/people/nm404"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Person not found"));
    }

    @Test
    void badParametersReturn400() throws Exception {
        mvc.perform(get("/api/movies").param("sort", "random")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/movies").param("size", "500")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/movies").param("yearFrom", "abc")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/movies/abc")).andExpect(status().isBadRequest());
    }
}
