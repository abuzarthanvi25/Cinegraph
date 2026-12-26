package it.unipi.lsmdb.cinegraph.repository;

import com.mongodb.client.AggregateIterable;
import com.mongodb.client.MongoCollection;
import it.unipi.lsmdb.cinegraph.repository.mongo.AnalyticsRepository;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class AnalyticsPipelineTests {
    @SuppressWarnings({"unchecked","rawtypes"})
    @Test void allPipelinesAreValidBsonAndSingleCollection() {
        MongoTemplate template=mock(MongoTemplate.class);
        MongoCollection<Document> ratings=mock(MongoCollection.class),movies=mock(MongoCollection.class);
        AggregateIterable<Document> results=mock(AggregateIterable.class);
        List<List<Document>> pipelines=new ArrayList<>();
        when(template.getCollection("ratings")).thenReturn(ratings);
        when(template.getCollection("movies")).thenReturn(movies);
        when(ratings.aggregate(anyList())).thenAnswer(i->{pipelines.add(i.getArgument(0));return results;});
        when(movies.aggregate(anyList())).thenAnswer(i->{pipelines.add(i.getArgument(0));return results;});
        when(results.allowDiskUse(true)).thenReturn(results);
        when(results.maxTime(60,TimeUnit.SECONDS)).thenReturn(results);
        when(results.into(any())).thenAnswer(i->i.getArgument(0));
        AnalyticsRepository repository=new AnalyticsRepository(template);
        repository.trend(List.of("Drama"),2020,2023);
        repository.supply(2000,2020,1);
        repository.underDiscovered("Drama",1,1000,20);
        repository.talent("ACTOR","Drama",2000,1,20);
        assertEquals(4,pipelines.size());
        for(var pipeline:pipelines) {
            assertTrue(pipeline.getFirst().containsKey("$match"));
            assertFalse(pipeline.toString().contains("$lookup"));
            assertFalse(pipeline.toString().contains("$graphLookup"));
        }
        assertTrue(pipelines.getFirst().stream().anyMatch(d->d.containsKey("$setWindowFields")));
        verify(template,times(1)).getCollection("ratings");
        verify(template,times(3)).getCollection("movies");
    }
}
