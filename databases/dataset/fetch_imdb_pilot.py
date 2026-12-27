#!/usr/bin/env python3
"""Fetch bounded REAL IMDb prefixes, retain only matching MovieLens titles/people.
Development evidence only: prefixes are intentionally incomplete, NOT complete IMDb data.
"""
import argparse,csv,gzip,io,json,urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

def fetch(name,target,key,destination,limit):
    url=f'https://datasets.imdbws.com/{name}.tsv.gz'
    request=urllib.request.Request(url,headers={'User-Agent':'CineGraph academic data pilot'})
    scanned=kept=0
    with urllib.request.urlopen(request,timeout=40) as remote:
        with gzip.GzipFile(fileobj=remote) as gz:
            with io.TextIOWrapper(gz,encoding='utf-8',newline='') as text:
                reader=csv.DictReader(text,delimiter='\t',quoting=csv.QUOTE_NONE)
                with open(destination/(name+'.tsv'),'w',encoding='utf-8',newline='') as out:
                    writer=csv.DictWriter(out,fieldnames=reader.fieldnames,delimiter='\t',quoting=csv.QUOTE_NONE,quotechar=None); writer.writeheader()
                    for row in reader:
                        scanned+=1
                        if row[key] in target: writer.writerow(row); kept+=1
                        if scanned>=limit: break
    return {'source':url,'scannedPrefixRows':scanned,'retainedRows':kept,'completeSource':False}

def main():
    p=argparse.ArgumentParser(description=__doc__); p.add_argument('--raw',required=True); p.add_argument('--rows',type=int,default=30000)
    a=p.parse_args(); dest=Path(a.raw)
    if any((dest/(name+'.tsv')).exists() for name in ('title.basics','title.ratings','title.principals','name.basics')):
        p.error('Refusing to overwrite IMDb inputs; use a fresh raw directory')
    with open(dest/'links.csv',encoding='utf-8') as f:
        targets={'tt'+r['imdbId'].zfill(7) for r in csv.DictReader(f) if r['imdbId']}
    jobs=[('title.basics',targets,'tconst'),('title.ratings',targets,'tconst'),('title.principals',targets,'tconst')]
    with ThreadPoolExecutor(max_workers=3) as pool:
        futures=[pool.submit(fetch,n,t,k,dest,a.rows) for n,t,k in jobs]
        results=[f.result() for f in futures]
    with open(dest/'title.principals.tsv',encoding='utf-8') as f:
        people={r['nconst'] for r in csv.DictReader(f,delimiter='\t',quoting=csv.QUOTE_NONE) if r['category'] in ('actor','actress','director')}
    results.append(fetch('name.basics',people,'nconst',dest,a.rows))
    (dest/'imdb_pilot_provenance.json').write_text(json.dumps({'warning':'REAL BUT PARTIAL PREFIX SAMPLE', 'files':results},indent=2))
    print(json.dumps(results,indent=2))
if __name__=='__main__': main()
