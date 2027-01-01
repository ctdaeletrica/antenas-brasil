#!/usr/bin/env python3
"""Gera a base do app (SQLite compactado + dados.json) a partir do estacoes_smp.zip da Anatel.

Uso: python3 tools/build_db.py estacoes_smp.zip PASTA_DE_SAIDA [URL_PUBLICA_DO_ARQUIVO]
Baixe em: https://www.anatel.gov.br/dadosabertos/paineis_de_dados/outorga_e_licenciamento/estacoes_smp.zip
"""
import csv, datetime, gzip, hashlib, io, json, os, sqlite3, statistics, sys, unicodedata, zipfile
from collections import Counter, defaultdict

GROUPS = {'VIVO': 0, 'CLARO': 1, 'TIM': 2, 'ALGAR': 3, 'BRISANET': 4}
OTHER = 5
NICE = {'VIVO': 'Vivo (Telefônica Brasil)', 'CLARO': 'Claro', 'TIM': 'TIM', 'ALGAR': 'Algar Telecom',
        'BRISANET': 'Brisanet', 'UNIFIQUE TELECOMUNICACOES S/A': 'Unifique', 'AMAZONIA 5G': 'Amazônia 5G',
        'IEZ! TELECOM': 'iez! telecom', 'SERCOMTEL': 'Sercomtel'}
GENS = {'2G', '3G', '4G', '5G'}
EMPTY = {'', '-', 'N/A', 'NA', '0', 'NULL'}


def key(s):
    return ''.join(c for c in unicodedata.normalize('NFD', s) if not unicodedata.combining(c)).lower().strip()


def clean(s):
    s = ' '.join(s.split())
    return '' if s.upper() in EMPTY else s


def band(s):
    """Faixa em MHz; vazio se não for um número possível, que o app não saberia ler."""
    s = s.strip()
    return str(int(s)) if s.isascii() and s.isdigit() and 100 <= int(s) <= 99999 else ''


def main(src, folder, url=''):
    os.makedirs(folder, exist_ok=True)
    out = os.path.join(folder, 'antenas.tmp.db')
    z = zipfile.ZipFile(src)
    info = next(i for i in z.infolist() if i.filename.lower().endswith('.csv'))
    y, m, d = info.date_time[:3]
    # O app compara esta data para saber o que é novo; adiantada, ela travaria as próximas atualizações.
    if datetime.date(y, m, d) > datetime.datetime.now(datetime.timezone.utc).date() + datetime.timedelta(1):
        sys.exit(f'Data do arquivo no futuro ({d:02}/{m:02}/{y}); nada foi publicado.')
    st, odd = {}, Counter()
    with io.TextIOWrapper(z.open(info), 'utf-8-sig', newline='') as f:
        r = csv.reader(f, delimiter=';')
        h = {k: i for i, k in enumerate(next(r))}
        iS, iB, iA, iO, iG, iF, iR, iN, iH, iM = (h[k] for k in (
            'Número Estação', 'Latitude decimal', 'Longitude decimal', 'Empresa Estação', 'Geração',
            'Faixa Estação', 'EnderecoEstacao', 'EndNumero', 'EndBairro', 'Município-UF'))
        for x in r:
            s = st.get(x[iS])
            if s is None:
                s = st[x[iS]] = {'pos': Counter(), 'op': x[iO], 'gen': defaultdict(set), 'city': '',
                                 'addr': (x[iR], x[iN], x[iH])}
            s['pos'][x[iB], x[iA]] += 1
            if x[iG] in GENS:
                s['gen'][x[iG]].add(band(x[iF]))
            elif x[iG]:
                odd[x[iG]] += 1
            if x[iM]:
                s['city'] = x[iM]
    if os.path.exists(out):
        os.remove(out)
    db = sqlite3.connect(out)
    db.executescript('''
        CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT);
        CREATE TABLE operator(id INTEGER PRIMARY KEY, name TEXT);
        CREATE TABLE city(id INTEGER PRIMARY KEY, name TEXT, uf TEXT, key TEXT, lat REAL, lon REAL, sites INT);
        CREATE TABLE site(id INTEGER PRIMARY KEY, station TEXT, op INT, operator_id INT, city_id INT,
                          lat REAL, lon REAL, tech TEXT, bands TEXT, address TEXT);''')
    ops, cities, rows, skipped = {}, defaultdict(list), [], []
    ids = {}
    for num, s in st.items():
        lat, lon = map(float, s['pos'].most_common(1)[0][0])
        if not (-34 <= lat <= 5.5 and -74.1 <= lon <= -28.5):
            skipped.append(num)
            continue
        o = ops.setdefault(s['op'], len(ops))
        c = ids.setdefault(s['city'], len(ids))
        cities[c].append((lat, lon))
        gens = sorted(s['gen'], reverse=True)
        bands = '; '.join(g + ': ' + ', '.join(sorted((b for b in s['gen'][g] if b), key=int)) + ' MHz'
                          for g in gens if any(s['gen'][g]))
        street, no, hood = map(clean, s['addr'])
        if no and street.endswith(no):
            no = ''
        rows.append((num, GROUPS.get(s['op'], OTHER), o, c, lat, lon, '/'.join(gens), bands,
                     ' - '.join(p for p in (', '.join(q for q in (street, no) if q), hood) if p)[:400]))
    rows.sort(key=lambda r: (round(r[4], 1), r[5]))
    db.executemany('INSERT INTO operator VALUES(?,?)', [(i, NICE.get(n, n)) for n, i in ops.items()])
    for full, i in ids.items():
        name, uf = full.rsplit(' - ', 1)
        p = cities[i]
        db.execute('INSERT INTO city VALUES(?,?,?,?,?,?,?)', (i, name, uf, key(name),
                   statistics.median(a for a, _ in p), statistics.median(b for _, b in p), len(p)))
    db.executemany('INSERT INTO site(station,op,operator_id,city_id,lat,lon,tech,bands,address) '
                   'VALUES(?,?,?,?,?,?,?,?,?)', rows)
    db.executescript('CREATE INDEX site_pos ON site(lat,lon,op);')
    db.executemany('INSERT INTO meta VALUES(?,?)', [('total', f'{len(rows):,}'.replace(',', '.')),
                   ('source', 'Anatel, dados abertos, estações licenciadas do SMP'), ('date', f'{d:02}/{m:02}/{y}'),
                   ('iso', f'{y}-{m:02}-{d:02}'), ('schema', '1')])
    db.commit()
    db.execute('VACUUM')
    if odd:
        print('Gerações desconhecidas, ignoradas:', odd.most_common(5))
    print(len(rows), 'estações;', len(ids), 'municípios; descartadas por coordenada fora do Brasil:', skipped)
    print(db.execute('SELECT o.name,s.op,COUNT(*) FROM site s JOIN operator o ON o.id=s.operator_id GROUP BY 1 ORDER BY 3 DESC').fetchall())
    print(db.execute('SELECT tech,COUNT(*) FROM site GROUP BY 1 ORDER BY 2 DESC').fetchall())
    for q in db.execute('SELECT s.*,c.name,c.uf FROM site s JOIN city c ON c.id=s.city_id ORDER BY random() LIMIT 6'):
        print(q)

    db.close()
    # Base muito menor que o normal indica download truncado ou mudança no arquivo: não publica.
    # Muito maior também é sinal de erro, e o app recusa acima de 200 MB.
    if not 100000 <= len(rows) <= 1000000 or not 5000 <= len(ids) <= 6000 or len(skipped) > 500 \
            or sum(odd.values()) > 1000 or os.path.getsize(out) > 150 << 20:
        sys.exit('Base fora do esperado; nada foi publicado.')
    with open(out, 'rb') as f:
        raw = f.read()
    os.remove(out)
    packed = gzip.compress(raw, 9, mtime=0)
    with open(os.path.join(folder, 'antenas.bin'), 'wb') as f:
        f.write(packed)
    with open(os.path.join(folder, 'dados.json'), 'w', encoding='utf-8') as f:
        json.dump({'schema': 1, 'iso': f'{y}-{m:02}-{d:02}', 'total': len(rows), 'size': len(packed),
                   'sha256': hashlib.sha256(packed).hexdigest(), 'url': url}, f, indent=1)
        f.write('\n')


main(*sys.argv[1:])
