#!/usr/bin/env python3
"""Download official sources; defaults to a small development dataset, not 32M."""
import argparse,json,shutil,urllib.request,zipfile
from pathlib import Path
FILES=['title.basics','title.ratings','title.principals','name.basics']
def fetch(url,path):
    if path.exists():raise ValueError(f'Exists: {path}; refusing overwrite')
    temporary=path.with_suffix(path.suffix+'.part')
    with urllib.request.urlopen(url,timeout=60) as remote, open(temporary,'wb') as out:
        shutil.copyfileobj(remote,out,length=1024*1024)
    temporary.rename(path)
def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--out',required=True);p.add_argument('--movielens',choices=['small','32m'],default='small');p.add_argument('--imdb',choices=['none','full'],default='none')
    a=p.parse_args();out=Path(a.out)
    if out.exists():p.error('Use a NEW raw directory')
    out.mkdir(parents=True);name='ml-latest-small' if a.movielens=='small' else 'ml-32m'
    url=f'https://files.grouplens.org/datasets/movielens/{name}.zip';archive=out/(name+'.zip');fetch(url,archive)
    with zipfile.ZipFile(archive) as z:
        for item in ('movies.csv','links.csv','ratings.csv','README.txt'):
            with z.open(name+'/'+item) as source,open(out/item,'wb') as target:shutil.copyfileobj(source,target)
    sources=[url]
    if a.imdb=='full':
        print('Downloading full IMDb snapshots. Requires substantial disk space and time.')
        for name in FILES:
            url=f'https://datasets.imdbws.com/{name}.tsv.gz';fetch(url,out/(name+'.tsv.gz'));sources.append(url)
    (out/'download_sources.json').write_text(json.dumps({'urls':sources,'imdb':'complete snapshot files requested' if a.imdb=='full' else 'not downloaded'},indent=2))
    print('Saved official inputs. Run validation next; downloads alone do not prove integrity.')
if __name__=='__main__':main()
