"""Small synthetic fixture with known answers; never represented as MovieLens statistics."""
import csv
from datetime import datetime, timezone
from pathlib import Path
import sys
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"dataset"))
from pipeline import run

def create(root):
    root=Path(root);raw=root/"raw";raw.mkdir(parents=True)
    def write(name,header,rows):
        with (raw/name).open("w",encoding="utf-8",newline="") as f:
            writer=csv.writer(f,delimiter="\t" if ".tsv" in name else ",")
            writer.writerow(header);writer.writerows(rows)
    def timestamp(year): return int(datetime(year,6,1,tzinfo=timezone.utc).timestamp())
    write("movies.csv",["movieId","title","genres"],[[1,"First Film (2000)","Drama"],[2,"Second Film (2001)","Drama"],[3,"Third Film (2002)","Drama|Comedy"],[4,"Other Film (2003)","Comedy"]])
    write("links.csv",["movieId","imdbId","tmdbId"],[[i,i,""] for i in range(1,5)])
    write("ratings.csv",["userId","movieId","rating","timestamp"],
          [[1,1,5,timestamp(2020)],[1,2,4,timestamp(2021)],[1,3,5,timestamp(2023)],
           [2,1,4,timestamp(2020)],[2,2,4,timestamp(2021)],[2,4,3,timestamp(2023)]])
    write("title.basics.tsv",["tconst","titleType","primaryTitle","startYear","runtimeMinutes"],
          [[f"tt{i:07}","movie",f"Film {i}",1999+i,90] for i in range(1,5)])
    write("title.ratings.tsv",["tconst","averageRating","numVotes"],[[f"tt{i:07}",8,100*i] for i in range(1,5)])
    # Director 1, regular actor 2, prior one-time actor 3, candidate 4, deceased candidate 5.
    roles=[(1,1,"director"),(1,2,"actor"),(1,3,"actor"),(2,1,"director"),(2,2,"actor"),
           (3,2,"actor"),(3,4,"actor"),(3,5,"actor"),(4,2,"actor"),(4,3,"actor")]
    counters={}
    credits=[]
    for movie,person,role in roles:
        counters[movie]=counters.get(movie,0)+1
        credits.append([f"tt{movie:07}",counters[movie],f"nm{person:07}",role])
    write("title.principals.tsv",["tconst","ordering","nconst","category"],credits)
    write("name.basics.tsv",["nconst","primaryName","birthYear","deathYear"],
          [[f"nm{i:07}",f"Person {i}",1960,2020 if i==5 else "\\N"] for i in range(1,6)])
    report=run(raw,root/"run","cinegraph-fixture",require_imdb=True)
    assert report["status"]=="PASS",report
    return root/"run"

if __name__=="__main__": print(create(sys.argv[1]))
