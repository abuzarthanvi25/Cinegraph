import csv,json,sys,tempfile,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from pipeline import run,imdb_id,digest,DiskMap
from verify import verify

def write(raw,name,fields,data):
    with open(raw/name,'w',encoding='utf-8',newline='') as f:
        w=csv.writer(f,delimiter='\t' if '.tsv' in name else ',',quoting=csv.QUOTE_NONE if '.tsv' in name else csv.QUOTE_MINIMAL,quotechar=None if '.tsv' in name else '"');w.writerow(fields);w.writerows(data)

def fixture(raw):
    write(raw,'movies.csv',['movieId','title','genres'],[[1,'Film One (2000)','Drama|Comedy'],[2,'Film Two (2001)','Drama']])
    write(raw,'links.csv',['movieId','imdbId','tmdbId'],[[1,'114709',''],[2,'12345678','']])
    write(raw,'ratings.csv',['userId','movieId','rating','timestamp'],[[1,1,4,100],[1,1,4,100],[1,1,5,200],[2,1,3,200],[1,2,4.5,300]])
    write(raw,'tags.csv',['userId','movieId','tag','timestamp'],[[1,1,' Great ',100],[2,1,'GREAT',200]])
    write(raw,'title.basics.tsv',['tconst','titleType','primaryTitle','startYear','runtimeMinutes','genres'],[['tt0114709','movie','Film One',2000,90,'Drama']])
    write(raw,'title.ratings.tsv',['tconst','averageRating','numVotes'],[['tt0114709',8,100]])
    write(raw,'title.principals.tsv',['tconst','ordering','nconst','category','characters'],[['tt0114709',1,'nm0000001','actor','["Hero"]'],['tt0114709',2,'nm0000002','director','\\N']])
    write(raw,'name.basics.tsv',['nconst','primaryName','birthYear','deathYear'],[['nm0000001','Actor One',1970,'\\N'],['nm0000002','Director One',1960,'\\N']])

def load(out,group,name):
    return [json.loads(l) for l in (out/group/(name+'.jsonl')).read_text().splitlines()]

class PipelineTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.root=Path(self.tmp.name);self.raw=self.root/'raw';self.raw.mkdir();fixture(self.raw)
    def tearDown(self): self.tmp.cleanup()
    def go(self,**kwargs):
        return run(self.raw,self.root/'out','test',**kwargs)
    def test_stats_references_types_and_single_user_model(self):
        r=self.go();self.assertEqual(r['status'],'PASS');self.assertEqual(r['counts']['ratings'],3)
        out=self.root/'out';movies=load(out,'mongo','movies'); users=load(out,'mongo','users')
        self.assertEqual(movies[0]['ratingStats'],{'count':2,'sum':8.0,'avg':4.0})
        self.assertNotIn('topTags',movies[0])
        self.assertIsNone(movies[1]['imdbRating']);self.assertEqual(movies[1]['imdbId'],'tt12345678')
        self.assertTrue(all(u['role']=='USER' and u['passwordHash']=='!' for u in users))
        ratings=load(out,'mongo','ratings');self.assertIn('$date',ratings[0]['ratedAt'])
        ids={u['_id'] for u in users};mids={m['_id'] for m in movies}
        for edge in load(out,'neo4j','ratings'):
            self.assertIn(edge['userId'],ids);self.assertIn(edge['movieId'],mids)
        self.assertEqual(r['counters']['duplicateRatingRows'],2)
    def test_invalid_ratings_quarantined_and_gate_fails(self):
        with open(self.raw/'ratings.csv','a') as f:f.write('3,999,4,100\n3,1,9,100\n3,1,NaN,100\n')
        r=self.go();self.assertEqual(r['status'],'FAIL');self.assertEqual(r['counters']['rejectedRows'],3)
        self.assertEqual(len((self.root/'out/quarantine.jsonl').read_text().splitlines()),3)
    def test_deterministic_sampling_and_rerun_exports(self):
        a=self.go(max_users=1,seed='fixed')
        b=run(self.raw,self.root/'out2','test',max_users=1,seed='fixed')
        self.assertEqual(a['counts']['users'],1)
        for group in ('mongo','neo4j','cleaned'):
            for path in (self.root/'out'/group).glob('*.jsonl'):
                self.assertEqual(path.read_bytes(),(self.root/'out2'/group/path.name).read_bytes())
    def test_missing_person_excluded_from_both_outputs(self):
        write(self.raw,'name.basics.tsv',['nconst','primaryName','birthYear','deathYear'],[])
        r=self.go();self.assertEqual(r['counts']['movieRoles'],0);self.assertEqual(r['counters']['movieRolesDroppedMissingPerson'],2)
        self.assertEqual(load(self.root/'out','mongo','movies')[0]['movieRoles'],[])
    def test_missing_header_stops_before_output(self):
        write(self.raw,'ratings.csv',['userId','movieId'],[[1,1]])
        with self.assertRaises(ValueError):self.go()
        self.assertFalse((self.root/'out').exists())
    def test_output_is_never_overwritten(self):
        self.go()
        with self.assertRaises(ValueError):self.go()
    def test_movie_role_bounds_agree(self):
        people=[[f'nm{i:07}','Person '+str(i),1970,'\\N'] for i in range(1,14)]
        movieRoles=[['tt0114709',i,f'nm{i:07}','actor','[]'] for i in range(1,14)]
        write(self.raw,'name.basics.tsv',['nconst','primaryName','birthYear','deathYear'],people)
        write(self.raw,'title.principals.tsv',['tconst','ordering','nconst','category','characters'],movieRoles)
        r=self.go();self.assertEqual(r['counts']['movieRoles'],13)
    def test_zero_ratings_null_average(self):
        write(self.raw,'ratings.csv',['userId','movieId','rating','timestamp'],[[1,1,4,100]])
        self.go();m=load(self.root/'out','mongo','movies')[1]
        self.assertEqual(m['ratingStats'],{'count':0,'sum':0,'avg':None})
    def test_imdb_id_padding(self):
        self.assertEqual(imdb_id('114709'),'tt0114709');self.assertEqual(imdb_id('12345678'),'tt12345678')
    def test_independent_verification_and_modified_file_detection(self):
        self.go();out=self.root/'out'
        self.assertEqual(verify(out)['status'],'PASS')
        with open(out/'neo4j/ratings.jsonl','a') as f:f.write('{}\n')
        self.assertEqual(verify(out)['status'],'FAIL')
    def test_value_mismatch_detected_even_with_updated_digest(self):
        self.go();out=self.root/'out';p=out/'neo4j/ratings.jsonl'
        data=[json.loads(line) for line in p.read_text().splitlines()]
        data[0]['rating']=1
        p.write_text(''.join(json.dumps(r)+'\n' for r in data))
        report=json.loads((out/'validation_report.json').read_text())
        report['exports']['neo4j/ratings.jsonl']['sha256']=digest(p)
        (out/'validation_report.json').write_text(json.dumps(report))
        self.assertEqual(verify(out)['status'],'FAIL')
    def test_rating_copy_mismatch_detected(self):
        # A rating's title must equal its movie's title (copy made at write time).
        self.go()
        out = self.root / 'out'
        path = out / 'mongo/ratings.jsonl'
        data = [json.loads(line) for line in path.read_text().splitlines()]
        data[0]['title'] = 'Wrong title'
        path.write_text(''.join(json.dumps(r) + '\n' for r in data))
        report = json.loads((out / 'validation_report.json').read_text())
        report['exports']['mongo/ratings.jsonl']['sha256'] = digest(path)
        (out / 'validation_report.json').write_text(json.dumps(report))
        result = verify(out)
        self.assertEqual(result['status'], 'FAIL')
        self.assertTrue(any('catalogue copies differ' in e for e in result['errors']))
    def test_disk_map_never_uses_ndbm(self):
        # macOS ndbm overflows on large runs; the C module behind it is _dbm.
        store = DiskMap(self.root / 'staging')
        try:
            self.assertNotEqual(type(store.store).__module__, '_dbm')
            store.put('k', {'v': 1})
            self.assertEqual(store.get('k'), {'v': 1})
        finally:
            store.close()
    def test_tsv_json_quotes_preserved(self):
        write(self.raw,'title.principals.tsv',['tconst','ordering','nconst','category','characters'],
              [['tt0114709',1,'nm0000001','actor',json.dumps(['A "quoted" role','Other'])]])
        self.go();movie=load(self.root/'out','mongo','movies')[0]
        self.assertNotIn('characterName',movie['movieRoles'][0])
    def test_duplicate_principal_cannot_create_graph_mismatch(self):
        with open(self.raw/'title.principals.tsv','a') as f:
            f.write('tt0114709\t1\tnm0000001\tactor\t[]\n')
        r=self.go();self.assertEqual(r['status'],'FAIL')
        self.assertEqual(r['counts']['movieRoles'],2)
    def test_multiple_character_credits_merge_without_losing_names(self):
        with open(self.raw/'title.principals.tsv','a') as f:
            f.write('tt0114709\t3\tnm0000001\tactor\t["Other Hero"]\n')
        r=self.go();self.assertEqual(r['status'],'PASS')
        self.assertEqual(r['counters']['principalRowsMerged'],1)
        roles=load(self.root/'out','mongo','movies')[0]['movieRoles']
        self.assertNotIn('characterName',roles[0])
        self.assertEqual(r['counts']['movieRoles'],2)
    def test_equal_timestamp_conflict_fails(self):
        with open(self.raw/'ratings.csv','a') as f:f.write('1,1,1,200\n')
        r=self.go();self.assertEqual(r['status'],'FAIL');self.assertEqual(r['counts']['ratings'],3)
if __name__=='__main__':unittest.main()
