"""
Holodex API から、各配信に登録された歌区間（曲名・開始秒・終了秒・原曲アーティスト・iTunes ID）を取得する。
APIキーは環境変数 HOLODEX_API_KEY（無ければ --env-file で指定したファイルの HOLODEX_API_KEY=...）から読み、
画面にもファイルにも出さない。キーは各自が Holodex の Account Settings で発行する。
データの利用条件: Holodex API のデータは Holodex API License（https://docs.holodex.net/#section/LICENSE）に従う。
同ライセンス第4条（Disclaimer of Warranty）のとおり、Holodex のデータは正確性を含め無保証。

実行方法:
    python3 fetch_holodex_songs.py <動画IDリスト.txt> <出力.json> [--interval 秒] [--env-file パス] [--resume]
      動画IDリスト.txt : 1行1動画ID（# 以降は注釈。data/streams.txt）
      出力.json        : {動画ID: Holodex の videos/{id}?include=songs の応答のうち曲データ作りに要る項目}
      --interval       : リクエスト間隔（既定 1.5 秒）
      --resume         : 出力.json に既にある動画は取り直さない（既定は全部取り直して最新にする）

依存: 標準ライブラリのみ（Python 3.10 以上）
"""
import argparse
import json
import os
import time
import urllib.error
import urllib.request
from pathlib import Path

def api_key(env_file: str | None) -> str:
    if os.environ.get("HOLODEX_API_KEY"):
        return os.environ["HOLODEX_API_KEY"]
    if env_file:
        for line in Path(env_file).expanduser().read_text().splitlines():
            if line.startswith("HOLODEX_API_KEY="):
                return line.split("=", 1)[1].strip()
    raise SystemExit("環境変数 HOLODEX_API_KEY を設定するか、--env-file でキーのファイルを指定してください")


def slim(v: dict) -> dict:
    """保存する項目を、曲データ作り（build_songs.py）に要るものだけに絞る（説明文などは持たない）"""
    if "error" in v:
        return v
    ch = v.get("channel") or {}
    return {
        "id": v.get("id"), "title": v.get("title"), "duration": v.get("duration"),
        "available_at": v.get("available_at"),
        "channel": {"id": ch.get("id"), "name": ch.get("name")},
        "songs": [{k: s.get(k) for k in ("name", "original_artist", "start", "end", "itunesid", "art")}
                  for s in v.get("songs") or []],
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("ids")
    ap.add_argument("out")
    ap.add_argument("--interval", type=float, default=1.5)
    ap.add_argument("--env-file")
    ap.add_argument("--resume", action="store_true")
    a = ap.parse_args()

    key = api_key(a.env_file)
    out = Path(a.out)
    got = json.loads(out.read_text(encoding="utf-8")) if a.resume and out.exists() else {}
    ids = [l.split("#")[0].strip() for l in Path(a.ids).read_text(encoding="utf-8").splitlines()]
    ids = [i for i in ids if i]
    for i, vid in enumerate(ids):
        if vid in got:
            continue
        req = urllib.request.Request(
            f"https://holodex.net/api/v2/videos/{vid}?include=songs",
            headers={"X-APIKEY": key, "User-Agent": "utawaku-player"})
        try:
            with urllib.request.urlopen(req, timeout=20) as r:
                got[vid] = slim(json.load(r))
        except urllib.error.HTTPError as e:
            got[vid] = {"error": e.code}
            if e.code == 429:
                print("429: 中断"); break
        n = len(got[vid].get("songs") or []) if "error" not in got[vid] else f"HTTP {got[vid]['error']}"
        print(f"{i + 1}/{len(ids)} {vid} songs={n}", flush=True)
        out.write_text(json.dumps(got, ensure_ascii=False, indent=1), encoding="utf-8")
        time.sleep(a.interval)


if __name__ == "__main__":
    main()
