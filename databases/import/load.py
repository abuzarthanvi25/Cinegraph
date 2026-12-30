#!/usr/bin/env python3
"""Load a validated snapshot into isolated staging databases. Never targets a live app."""
import argparse,hashlib,json,os
from pathlib import Path
import sys
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"dataset"))
from verify import verify

def batches(path,size=1000,decode=json.loads):
    batch=[]
    with open(path,encoding='utf-8') as f:
        for line in f:
            if line.strip():batch.append(decode(line))
            if len(batch)>=size:yield batch;batch=[]
    if batch:yield batch

def mongo(root,report,db_name,digest):
    from pymongo import MongoClient,ReplaceOne
    from bson import json_util
    uri=os.environ['MONGO_URI']
    if not db_name.startswith('cinegraph_stage_'):raise ValueError('Mongo DB must start with cinegraph_stage_')
    with MongoClient(uri,serverSelectionTimeoutMS=10000) as client:
        db=client[db_name];existing=db.list_collection_names()
        if 'pending_sync' in existing and db.pending_sync.count_documents({'$nor':[{'_id':'sequence','value':0}]}):
            raise ValueError('Runtime mutation state exists; refuse offline reload')
        marker=db.import_runs.find_one({'_id':'snapshot'}) if 'import_runs' in existing else None
        if existing and (not marker or marker.get('digest')!=digest):raise ValueError('Staging DB contains different/untracked data')
        db.import_runs.update_one({'_id':'snapshot'},{'$set':{'digest':digest,'state':'LOADING'}},upsert=True)
        for name in ('movies','users','people','ratings'):
            for batch in batches(root/'mongo'/(name+'.jsonl'),decode=json_util.loads):
                db[name].bulk_write([ReplaceOne({'_id':d['_id']},d,upsert=True) for d in batch],ordered=True)
            if db[name].count_documents({})!=report['counts'][name]:raise ValueError('Count mismatch: '+name)
        db.ratings.create_index([('genres',1),('ratedAt',1)])
        db.ratings.create_index([('userId',1),('ratedAt',-1)])
        db.ratings.create_index('movieId')
        db.movies.create_index([('genres',1),('releaseYear',1)])
        db.movies.create_index('movieRoles.personId')
        db.movies.create_index('imdbId',unique=True,partialFilterExpression={'imdbId':{'$type':'string'}})
        db.people.create_index('knownFor.movieId')
        db.movies.create_index([('title','text')])
        db.people.create_index([('name','text')])
        db.users.create_index('username',unique=True)
        db.pending_sync.create_index('sequence',unique=True,partialFilterExpression={'sequence':{'$type':'number'}})
        db.pending_sync.update_one({'_id':'sequence'},{'$setOnInsert':{'value':0}},upsert=True)
        stats=list(db.movies.aggregate([{'$group':{'_id':None,'n':{'$sum':'$ratingStats.count'},'total':{'$sum':'$ratingStats.sum'}}}]))
        ratings=list(db.ratings.aggregate([{'$group':{'_id':None,'n':{'$sum':1},'total':{'$sum':'$rating'}}}]))
        if stats[0]['n']!=ratings[0]['n'] or stats[0]['total']!=ratings[0]['total']:raise ValueError('Mongo ratingStats mismatch')
        db.import_runs.update_one({'_id':'snapshot'},{'$set':{'state':'COMPLETE'}})
    return 'MongoDB snapshot loaded; counts and statistics checked'

def neo4j(root,report,db_name,digest):
    from neo4j import GraphDatabase
    # Use a dedicated fresh Neo4j instance/database. Guard against live/unknown contents.
    uri=os.environ['NEO4J_URI'];user=os.environ.get('NEO4J_USER','neo4j');password=os.environ['NEO4J_PASSWORD']
    with GraphDatabase.driver(uri,auth=(user,password)) as driver:
        driver.verify_connectivity()
        with driver.session(database=db_name) as s:
            n=s.run('MATCH (n) RETURN count(n) AS n').single()['n']
            if s.run('MATCH (c:SyncCursor) RETURN count(c) AS n').single()['n'] or s.run('MATCH ()-[r:WATCHLISTED]->() RETURN count(r) AS n').single()['n']:
                raise ValueError('Runtime graph state exists; refuse offline reload')
            marker=s.run('MATCH (r:IngestionRun {id:$id}) RETURN r.digest AS digest',id='snapshot').single()
            if n and (not marker or marker['digest']!=digest):raise ValueError('Neo4j contains different/untracked data; use a fresh staging instance')
            s.run('MERGE (r:IngestionRun {id:$id}) SET r.digest=$digest,r.state="LOADING"',id='snapshot',digest=digest).consume()
            for label in ('User','Movie','Person','SyncCursor'):
                s.run(f'CREATE CONSTRAINT {label.lower()}_id IF NOT EXISTS FOR (n:{label}) REQUIRE n.id IS UNIQUE').consume()
            for filename,label in [('users','User'),('movies','Movie'),('people','Person')]:
                query=f'UNWIND $rows AS row MERGE (n:{label} {{id:row.id}}) SET n += row RETURN count(n) AS n'
                for batch in batches(root/'neo4j'/(filename+'.jsonl')):
                    count=s.execute_write(lambda tx:tx.run(query,rows=batch).single()['n'])
                    if count!=len(batch):raise ValueError('Node batch mismatch')
            queries={'ratings':'''UNWIND $rows AS row MATCH (u:User {id:row.userId}) MATCH (m:Movie {id:row.movieId})
              MERGE (u)-[r:RATED]->(m) SET r.rating=row.rating RETURN count(r) AS n''',
              'ACTED_IN':'''UNWIND $rows AS row MATCH (p:Person {id:row.personId}) MATCH (m:Movie {id:row.movieId})
              MERGE (p)-[r:ACTED_IN]->(m) RETURN count(r) AS n''',
              'DIRECTED':'''UNWIND $rows AS row MATCH (p:Person {id:row.personId}) MATCH (m:Movie {id:row.movieId})
              MERGE (p)-[r:DIRECTED]->(m) RETURN count(r) AS n'''}
            for batch in batches(root/'neo4j/ratings.jsonl'):
                count=s.execute_write(lambda tx:tx.run(queries['ratings'],rows=batch).single()['n'])
                if count!=len(batch):raise ValueError('Missing rating endpoints')
            for batch in batches(root/'neo4j/movieRoles.jsonl'):
                for kind in ('ACTED_IN','DIRECTED'):
                    subset=[r for r in batch if r['type']==kind]
                    if subset:
                        count=s.execute_write(lambda tx:tx.run(queries[kind],rows=subset).single()['n'])
                        if count!=len(subset):raise ValueError('Missing credit endpoints')
            for label,key in [('User','users'),('Movie','movies'),('Person','people')]:
                if s.run(f'MATCH (n:{label}) RETURN count(n) AS n').single()['n']!=report['counts'][key]:raise ValueError('Node count mismatch')
            if s.run('MATCH ()-[r:RATED]->() RETURN count(r) AS n').single()['n']!=report['counts']['ratings']:raise ValueError('Rating count mismatch')
            if s.run('MATCH ()-[r:ACTED_IN|DIRECTED]->() RETURN count(r) AS n').single()['n']!=report['counts']['movieRoles']:raise ValueError('MovieRole count mismatch')
            s.run('MATCH (r:IngestionRun {id:"snapshot"}) SET r.state="COMPLETE"').consume()
    return 'Neo4j snapshot loaded; endpoint matches and counts checked'

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('target',choices=['mongo','neo4j']);p.add_argument('--run',required=True);p.add_argument('--database',required=True)
    a=p.parse_args();root=Path(a.run);path=root/'validation_report.json';report=json.loads(path.read_text())
    if report['status']!='PASS':p.error('Refusing to ingest a failed validation run')
    if report.get('schemaVersion')!='revised-uml-2.0':p.error('Wrong data contract version')
    if verify(root)['status']!='PASS':p.error('Independent export verification failed')
    for relative,info in report['exports'].items():
        h=hashlib.sha256()
        with open(root/relative,'rb') as f:
            for block in iter(lambda:f.read(1024*1024),b''):h.update(block)
        if h.hexdigest()!=info['sha256']:p.error('Export changed after validation: '+relative)
    digest=hashlib.sha256(path.read_bytes()).hexdigest()
    try: print((mongo if a.target=='mongo' else neo4j)(root,report,a.database,digest))
    except (ValueError,KeyError) as e:p.exit(2,str(e)+'\n')
if __name__=='__main__':main()
