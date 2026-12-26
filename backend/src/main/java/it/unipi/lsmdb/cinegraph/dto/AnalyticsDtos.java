package it.unipi.lsmdb.cinegraph.dto;
public final class AnalyticsDtos {
    private AnalyticsDtos() {}
    public record Trend(String genre,int year,long ratings,double avgRating,Double growthPct) {}
    public record Supply(String genre,long titles,long ratings,double ratingsPerTitle,Double avgRating) {}
    public record Discovery(int id,String title,double avgRating,long ratings,long imdbVotes,double genreAverage,double lift) {}
    public record Talent(String id,String name,long films,long ratings,Double avgRating) {}
}
