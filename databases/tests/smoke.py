"""Exercise the API on a dedicated, freshly imported synthetic fixture. Mutates test data."""
import json,os,urllib.request,urllib.error,uuid,time
from pymongo import MongoClient
from neo4j import GraphDatabase

BASE=os.getenv("CINEGRAPH_TEST_URL","http://127.0.0.1:8080")
ADMIN=os.environ["ADMIN_USERNAME"]; PASSWORD=os.environ["ADMIN_PASSWORD"]
MONGO=os.environ["MONGO_URI"]; NEO=os.environ["NEO4J_URI"]
checks=[]
def call(method,path,body=None,token=None,status=200):
    headers={"Content-Type":"application/json"}
    if token: headers["Authorization"]="Bearer "+token
    req=urllib.request.Request(BASE+"/api"+path,data=json.dumps(body).encode() if body is not None else None,headers=headers,method=method)
    try:
        with urllib.request.urlopen(req,timeout=90) as res: response=res.status;raw=res.read()
    except urllib.error.HTTPError as error: response=error.code;raw=error.read()
    assert response==status,(method,path,response,raw)
    return json.loads(raw) if raw else None

def check(label,condition):
    assert condition,label
    checks.append(label);print("PASS",label,flush=True)

def wait_sync(db):
    for _ in range(60):
        if db.pending_sync.count_documents({"sequence":{"$exists":True}})==0:return True
        time.sleep(1)
    return False

def main():
    db=MongoClient(MONGO).get_default_database()
    assert db.name.startswith("cinegraph_stage_") and db.movies.count_documents({})==4, "Use fresh synthetic staging data only"
    admin=call("POST","/auth/login",{"username":ADMIN,"password":PASSWORD})["token"]
    check("catalogue pagination",len(call("GET","/movies?size=2"))==2)
    check("catalogue detail and text search",call("GET","/movies/1")["title"].startswith("First") and len(call("GET","/movies?q=First"))==1)
    check("person detail",call("GET","/people/nm0000001")["name"]=="Person 1")
    check("people search",len(call("GET","/people?q=Person&size=2"))==2)
    check("G1 related films",call("GET","/movies/1/also-liked")[0]["id"]==2)
    call("GET","/insights/supply-gap",status=401);check("anonymous analyst denied",True)
    username="test_"+uuid.uuid4().hex[:12];password="Fixture-password-2026"
    auth=call("POST","/auth/register",{"username":username,"password":password})
    token=auth["token"];uid=auth["account"]["id"]
    check("registration graph synchronized",wait_sync(db))
    check("login and current account",call("POST","/auth/login",{"username":username,"password":password})["account"]["id"]==uid and call("GET","/users/me",token=token)["id"]==uid)
    call("GET","/admin/health",token=token,status=403);call("GET","/insights/talent",token=token,status=403);check("ordinary user role enforcement",True)
    # Analysts see all queries; role changes take effect immediately without re-login.
    call("PUT",f"/admin/users/{uid}/role",{"role":"ANALYST"},admin)
    trend=call("GET","/insights/demand-trend?genres=Drama&from=2020&to=2023",token=token)
    check("A missing calendar year gives null growth",[(r["year"],r["growthPct"]) for r in trend]==[(2020,None),(2021,0.0),(2023,None)])
    supply=call("GET","/insights/supply-gap?yearFrom=2000&yearTo=2003&minTitles=1",token=token)
    drama=next(r for r in supply if r["genre"]=="Drama")
    check("B weighted average",drama["titles"]==3 and drama["ratings"]==5 and drama["avgRating"]==4.4)
    disc=call("GET","/insights/under-discovered?genre=Drama&minRatings=1&maxVotes=1000",token=token)
    check("C weighted discovery",disc[0]["id"]==3 and abs(disc[0]["genreAverage"]-4.4)<1e-8)
    talent=call("GET","/insights/talent?role=ACTOR&yearFrom=2000&minFilms=1",token=token)
    check("D principal actor ranking",talent[0]["id"]=="nm0000002" and talent[0]["films"]==4)
    cast=call("GET","/insights/casting/nm0000001?minShared=1",token=token)
    check("G3 excludes deceased and prior one-time actor",[r["id"] for r in cast]==["nm0000004"])
    call("POST","/users/me/watchlist/1",token=token)
    check("watchlist and G2 recommendation",call("GET","/users/me/watchlist",token=token)[0]["id"]==1 and call("GET","/users/me/recommendations",token=token)[0]["id"]==2)
    call("DELETE","/users/me/watchlist/1",token=token)
    check("watchlist removal",call("GET","/users/me/watchlist",token=token)==[])
    call("PUT","/users/me/ratings/1",{"rating":4.3},token,status=400)
    first=call("PUT","/users/me/ratings/1",{"rating":3},token)
    second=call("PUT","/users/me/ratings/1",{"rating":5},token)
    check("rating replacement does not double count",wait_sync(db) and db.movies.find_one({"_id":1})["ratingStats"]=={"count":3,"sum":14,"avg":14/3})
    check("own rating and list",call("GET","/users/me/ratings/1",token=token)["rating"]==5 and len(call("GET","/users/me/ratings",token=token))==1)
    call("DELETE","/users/me/ratings/1",token=token)
    check("rating removal adjusts stats",db.movies.find_one({"_id":1})["ratingStats"]=={"count":2,"sum":9,"avg":4.5})
    call("PUT","/users/me",{"username":username+"_x","currentPassword":password},token)
    check("account edit",call("GET","/users/me",token=token)["username"]==username+"_x")
    new={"title":"New fixture film","releaseYear":2026,"runtimeMinutes":100,"genres":["Drama"],"movieRoles":[{"personId":"nm0000004","roleType":"ACTOR"}]}
    created=call("POST","/admin/movies",new,admin);mid=created["movie"]["id"]
    check("admin movie created",wait_sync(db) and mid>4)
    call("PUT",f"/users/me/ratings/{mid}",{"rating":4},token)
    assert wait_sync(db)
    call("POST",f"/users/me/watchlist/{mid}",token=token)
    new["title"]="Changed fixture title";new["genres"]=["Comedy"]
    changed=call("PUT",f"/admin/movies/{mid}",new,admin)
    check("movie edit copies and watchlist preserved",wait_sync(db) and db.ratings.find_one({"movieId":mid})["title"]==new["title"] and call("GET","/users/me/watchlist",token=token)[0]["title"]==new["title"])
    call("PUT","/admin/people/nm0000004",{"name":"Renamed actor","birthYear":1960},admin)
    check("person edit propagated",call("GET",f"/movies/{mid}")["movieRoles"][0]["name"]=="Renamed actor")
    call("DELETE",f"/admin/ratings/{uid}:{mid}",token=admin)
    check("admin moderation removes rating",db.ratings.count_documents({"movieId":mid})==0)
    call("DELETE",f"/admin/movies/{mid}",token=admin)
    assert wait_sync(db)
    check("movie deletion cascade",db.movies.find_one({"_id":mid}) is None and call("GET","/users/me/watchlist",token=token)==[])
    call("PUT",f"/users/me/ratings/2",{"rating":5},token)
    call("DELETE","/users/me",token=token)
    assert wait_sync(db)
    call("GET","/users/me",token=token,status=401)
    check("account deletion and rating cascade",db.users.find_one({"_id":uid}) is None and db.ratings.count_documents({"userId":uid})==0)
    health=call("GET","/admin/health",token=admin)
    check("health and no pending events",health["mongo"] and health["neo4j"] and health["pendingSync"]==0)
    with GraphDatabase.driver(NEO,auth=(os.getenv("NEO4J_USER","neo4j"),os.environ["NEO4J_PASSWORD"])) as driver:
        records,_,_=driver.execute_query("MATCH (u:User)-[r:RATED]->(m:Movie) RETURN u.id AS userId,m.id AS movieId,r.rating AS rating")
        actual={(r["userId"],r["movieId"],r["rating"]) for r in records}
        expected={(r["userId"],r["movieId"],r["rating"]) for r in db.ratings.find()}
        check("all current ratings identical in both databases",actual==expected)
    print(json.dumps({"status":"PASS","checks":checks,"count":len(checks)},indent=2))
if __name__=="__main__": main()
