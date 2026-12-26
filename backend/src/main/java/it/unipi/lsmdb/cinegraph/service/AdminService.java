package it.unipi.lsmdb.cinegraph.service;

import it.unipi.lsmdb.cinegraph.dto.AdminDtos.*;
import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Mutation;
import it.unipi.lsmdb.cinegraph.exception.NotFoundException;
import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository;
import it.unipi.lsmdb.cinegraph.repository.neo4j.GraphSyncRepository;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

@Service
public class AdminService {
    private final MutationRepository mongo;
    private final GraphSyncRepository graph;
    private final SyncService sync;
    private final String imdbFile;
    public AdminService(MutationRepository mongo,GraphSyncRepository graph,SyncService sync,@Value("${cinegraph.imdb.ratings-file:}") String imdbFile) {
        this.mongo=mongo;this.graph=graph;this.sync=sync;this.imdbFile=imdbFile;
    }
    private static String text(String value,String field) {
        if(value==null||value.isBlank()||value.length()>500) throw new IllegalArgumentException("Invalid "+field);
        return value.trim();
    }
    private static void year(Integer value) {
        if(value!=null&&(value<1800||value>2100)) throw new IllegalArgumentException("Invalid year");
    }
    private static Document movie(MutationRepository.Tx tx,int id,MovieInput input,Document old) {
        String title=text(input.title(),"title");year(input.releaseYear());
        if(input.runtimeMinutes()!=null&&input.runtimeMinutes()<1) throw new IllegalArgumentException("Invalid runtime");
        if(input.imdbId()!=null&&!input.imdbId().matches("tt[0-9]{7,}")) throw new IllegalArgumentException("Invalid IMDb ID");
        if(input.imdbRating()!=null&&(!Double.isFinite(input.imdbRating())||input.imdbRating()<1||input.imdbRating()>10))
            throw new IllegalArgumentException("Invalid IMDb rating");
        if(input.imdbVotes()!=null&&input.imdbVotes()<0) throw new IllegalArgumentException("Invalid IMDb votes");
        List<String> genres=input.genres()==null?List.of():input.genres().stream().map(g->text(g,"genre")).distinct().sorted().toList();
        List<Document> roles=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        if(input.movieRoles()!=null) for(Credit credit:input.movieRoles()) {
            if(credit==null||credit.personId()==null||credit.roleType()==null||!List.of("ACTOR","DIRECTOR").contains(credit.roleType()))
                throw new IllegalArgumentException("Invalid movie role");
            if(!seen.add(credit.personId()+":"+credit.roleType())) throw new IllegalArgumentException("Duplicate movie role");
            Document person=tx.get("people",credit.personId());
            if(person==null) throw new NotFoundException("Person "+credit.personId()+" not found");
            roles.add(new Document("personId",credit.personId()).append("name",person.getString("name")).append("roleType",credit.roleType()));
        }
        // Keep the embedded cast uncapped as required by the revised UML. Mongo's BSON size limit still applies.
        return new Document("_id",id).append("title",title).append("releaseYear",input.releaseYear())
                .append("runtimeMinutes",input.runtimeMinutes()).append("genres",genres).append("imdbId",input.imdbId())
                .append("imdbRating",input.imdbRating()).append("imdbVotes",input.imdbVotes())
                .append("ratingStats",old==null?new Document("count",0L).append("sum",0d).append("avg",null):old.get("ratingStats"))
                .append("movieRoles",roles);
    }
    public MovieResult saveMovie(Integer id,MovieInput input) {
        record Change(Document movie,long sequence) {}
        Change result=mongo.transaction(tx->{
            int movieId=id==null?tx.nextMovieId():id;
            Document old=id==null?null:tx.get("movies",id);
            if(id!=null&&old==null) throw new NotFoundException("Movie not found");
            Document updated=movie(tx,movieId,input,old);
            if(old==null) tx.insert("movies",updated);else tx.replace("movies",updated);
            if(old!=null) {
                tx.updateMany("ratings",eq("movieId",movieId),combine(set("title",updated.get("title")),set("genres",updated.get("genres"))));
                tx.updateMany("people",eq("knownFor.movieId",movieId),set("knownFor.$[k].title",updated.get("title")),List.of(eq("k.movieId",movieId)));
                // Snapshot known-for lists retain their ranking, but never point at a removed credit.
                List<String> retained=updated.getList("movieRoles",Document.class).stream().map(r->r.getString("personId")).distinct().toList();
                tx.updateMany("people",and(eq("knownFor.movieId",movieId),nin("_id",retained)),pull("knownFor",new Document("movieId",movieId)));
            }
            return new Change(updated,tx.enqueue("MOVIE",new Document("id",movieId)));
        });
        return new MovieResult(CatalogueService.movieDto(result.movie()),sync.pendingAfter(result.sequence()));
    }
    public Mutation deleteMovie(int id) {
        Long event=mongo.transaction(tx->{
            if(tx.get("movies",id)==null) return null;
            tx.deleteMany("ratings",eq("movieId",id));
            tx.updateMany("people",eq("knownFor.movieId",id),pull("knownFor",new Document("movieId",id)));
            tx.delete("movies",id);
            return tx.enqueue("MOVIE",new Document("id",id));
        });
        return new Mutation(event!=null&&sync.pendingAfter(event));
    }
    public PersonResult editPerson(String id,PersonInput input) {
        String name=text(input.name(),"name");year(input.birthYear());year(input.deathYear());
        if(input.birthYear()!=null&&input.deathYear()!=null&&input.deathYear()<input.birthYear()) throw new IllegalArgumentException("Death year before birth year");
        record Change(Document person,long sequence) {}
        Change value=mongo.transaction(tx->{
            Document person=tx.get("people",id);
            if(person==null) throw new NotFoundException("Person not found");
            person.put("name",name);person.put("birthYear",input.birthYear());person.put("deathYear",input.deathYear());
            tx.replace("people",person);
            tx.updateMany("movies",eq("movieRoles.personId",id),set("movieRoles.$[r].name",name),List.of(eq("r.personId",id)));
            return new Change(person,tx.enqueue("PERSON",new Document("id",id)));
        });
        return new PersonResult(CatalogueService.personDto(value.person()),sync.pendingAfter(value.sequence()));
    }
    public Health health() {
        boolean mongoOk=false,neoOk=false;String primary=null;List<String> members=List.of();Long pending=null;
        try {
            Document hello=mongo.mongoHealth();mongoOk=true;primary=hello.getString("primary");members=hello.getList("hosts",String.class,List.of());pending=mongo.backlog();
        } catch(RuntimeException ignored) { /* report individual store status */ }
        try { neoOk=graph.ping(); } catch(RuntimeException ignored) {}
        return new Health(mongoOk,neoOk,primary,members,pending);
    }
    // Server-configured file only; no client-supplied path. Each row is a replacement, not an increment.
    public Refresh refreshImdb() {
        if(imdbFile.isBlank()) throw new IllegalArgumentException("Set IMDB_RATINGS_FILE on the server");
        Path path=Path.of(imdbFile);
        long sourceRows=0,modified=0;
        List<Document> batch=new ArrayList<>();
        try(InputStream file=Files.newInputStream(path);
            InputStream data=imdbFile.endsWith(".gz")?new GZIPInputStream(file):file;
            BufferedReader reader=new BufferedReader(new InputStreamReader(data,StandardCharsets.UTF_8))) {
            if(!"tconst\taverageRating\tnumVotes".equals(reader.readLine())) throw new IllegalArgumentException("Unexpected IMDb ratings header");
            for(String line;(line=reader.readLine())!=null;) {
                String[] row=line.split("\t",-1);
                if(row.length!=3||!row[0].matches("tt[0-9]{7,}")) throw new IllegalArgumentException("Invalid IMDb row at "+(sourceRows+2));
                double score=Double.parseDouble(row[1]);long votes=Long.parseLong(row[2]);
                if(!Double.isFinite(score)||score<1||score>10||votes<0) throw new IllegalArgumentException("Invalid IMDb rating row");
                batch.add(new Document("imdbId",row[0]).append("imdbRating",score).append("imdbVotes",votes));sourceRows++;
                if(batch.size()==1000) { modified+=mongo.refreshImdb(batch);batch.clear(); }
            }
            modified+=mongo.refreshImdb(batch);
        } catch(IOException e) { throw new IllegalArgumentException("Cannot read configured IMDb ratings file"); }
        return new Refresh(sourceRows,modified);
    }
}
