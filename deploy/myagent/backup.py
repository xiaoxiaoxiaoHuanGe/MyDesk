"""Daily, consistent, host-only backups. Retain seven verified generations."""
import os
import hashlib
from pathlib import Path
import sqlite3
import tarfile
import tempfile
from datetime import datetime, timezone

def main():
    os.umask(0o077)
    base=Path('/opt/myagent')
    target=base/'backups'
    target.mkdir(mode=0o700,exist_ok=True)
    day=datetime.now(timezone.utc).strftime('%Y%m%d')
    items=[]
    with tempfile.TemporaryDirectory(dir=target) as tmp:
        tmp=Path(tmp)
        for name in ('assistant.sqlite3','watch.sqlite3'):
            with sqlite3.connect('file:'+str(base/'state'/name)+'?mode=ro',uri=True) as src,sqlite3.connect(tmp/name) as out:
                src.backup(out)
                if out.execute('pragma quick_check').fetchone()[0]!='ok':raise ValueError('Backup invalid')
            items.append(name)
        with tarfile.open(tmp/'bundle','w:gz',compresslevel=2) as tar:
            for name in items:tar.add(tmp/name,arcname=name,recursive=False)
        with tarfile.open(tmp/'bundle','r:gz') as check:
            for name in items:
                with check.extractfile(name) as archived,(tmp/name).open('rb') as original:
                    if hashlib.file_digest(archived,'sha256').digest()!=hashlib.file_digest(original,'sha256').digest():
                        raise ValueError('Archive mismatch')
        (tmp/'bundle').rename(target/('agent-'+day+'.tgz'))
    for path in sorted(target.glob('agent-????????.tgz'))[:-7]:
        if path.is_file() and not path.is_symlink():path.unlink()

if __name__=='__main__':main()
