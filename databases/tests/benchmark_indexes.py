"""Compare query access paths on a loaded Mongo database; output measured results only."""
import argparse,json,math,os,statistics,time
from pymongo import MongoClient

def measure(db,collection,query,hint=None):
    command={"find":collection,"filter":query,"limit":1000}
    if hint is not None:command["hint"]=hint
    def execute():
        t=time.perf_counter()
        stats=db.command("explain",command,verbosity="executionStats")["executionStats"]
        return (time.perf_counter()-t)*1000,stats
    execute()
    samples=[execute() for _ in range(7)]
    durations=sorted(t for t,_ in samples);stats=samples[-1][1]
    return {"medianMs":statistics.median(durations),"p95Ms":durations[math.ceil(.95*len(durations))-1],
            "docsExamined":stats["totalDocsExamined"],"keysExamined":stats["totalKeysExamined"],"returned":stats["nReturned"]}

def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument("--genre",default="Drama");a=parser.parse_args()
    db=MongoClient(os.environ["MONGO_URI"]).get_default_database()
    rating=db.ratings.find_one();movie=db.movies.find_one({"movieRoles.0":{"$exists":True}});person=db.people.find_one()
    if not rating or not movie or not person: raise SystemExit("Load a dataset with ratings and credits first")
    cases=[
        ("ratings genre/date","ratings",{"genres":a.genre,"ratedAt":{"$gte":rating["ratedAt"]}},{"genres":1,"ratedAt":1}),
        ("ratings by user","ratings",{"userId":rating["userId"]},{"userId":1,"ratedAt":-1}),
        ("ratings by movie","ratings",{"movieId":rating["movieId"]},{"movieId":1}),
        ("movies genre/year","movies",{"genres":a.genre,"releaseYear":{"$gte":2000}},{"genres":1,"releaseYear":1}),
        ("movies by cast","movies",{"movieRoles.personId":movie["movieRoles"][0]["personId"]},{"movieRoles.personId":1}),
        ("movie title text","movies",{"$text":{"$search":movie["title"].split()[0]}},None),
        ("person name text","people",{"$text":{"$search":person["name"].split()[0]}},None)]
    results=[]
    for label,collection,query,index in cases:
        row={"name":label,"indexed":measure(db,collection,query,index)}
        if index:row["natural"]=measure(db,collection,query,{"$natural":1})
        else:row["natural"]="Not applicable: MongoDB $text requires the text index"
        results.append(row)
    print(json.dumps({"database":db.name,"server":db.command("buildInfo")["version"],"method":"one warm-up, seven explain executionStats calls, limit 1000; access-path benchmark, not full OLAP timing","results":results},indent=2))
if __name__=="__main__":main()
