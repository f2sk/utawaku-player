"""
新しい歌枠の候補を探す。Holodex から奏のチャンネルの過去の配信を全部ページ送りで取り、
曲が登録されている（songcount > 0）のに data/streams.txt にも data/excluded.txt にも無いものを候補として書き出す。
候補を streams.txt（入れる）か excluded.txt（入れない）へ振り分けるのは人が行う（メンバー限定でないか等も確かめる）。

APIキーは環境変数 HOLODEX_API_KEY（無ければ --env-file で指定したファイルの HOLODEX_API_KEY=...）から読み、
画面にもファイルにも出さない。

実行方法:
    python tools/check_new_streams.py [--env-file パス] [--out 候補.md]
      --out : 候補を Markdown の一覧で書き出す（GitHub の Issue 本文用）。候補が無ければファイルを作らない
      終了コード: 0 = 候補なし / 0 以外は異常（候補の有無は --out のファイルの有無で見る）

依存: 標準ライブラリのみ（Python 3.10 以上）
データの利用条件: Holodex API のデータは Holodex API License（https://docs.holodex.net/#section/LICENSE）に従う。
"""
import argparse
import json
import sys
import time
import urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from fetch_holodex_songs import api_key  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
KANADE = "UCWQtYtq9EOB4-I5P-3fh8lA"
JST = timezone(timedelta(hours=9))


def ids_in(path: Path) -> set[str]:
    return {l.split("#")[0].strip() for l in path.read_text(encoding="utf-8").splitlines()} - {""}


def past_videos(key: str) -> list[dict]:
    out, off = [], 0
    while True:
        req = urllib.request.Request(
            f"https://holodex.net/api/v2/videos?channel_id={KANADE}&status=past&limit=50&offset={off}&paginated=1",
            headers={"X-APIKEY": key, "User-Agent": "utawaku-player"})
        with urllib.request.urlopen(req, timeout=30) as r:
            d = json.load(r)
        items = d["items"]
        out += items
        off += 50
        if not items or off >= int(d["total"]):
            return out
        time.sleep(1.5)


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    ap = argparse.ArgumentParser()
    ap.add_argument("--env-file")
    ap.add_argument("--out")
    a = ap.parse_args()

    known = ids_in(ROOT / "data/streams.txt") | ids_in(ROOT / "data/excluded.txt")
    videos = past_videos(api_key(a.env_file))
    cand = sorted((v for v in videos if (v.get("songcount") or 0) > 0 and v["id"] not in known),
                  key=lambda v: v["available_at"])
    print(f"過去の動画 {len(videos)} 本、曲の登録あり {sum(1 for v in videos if v.get('songcount'))} 本、候補 {len(cand)} 本")
    rows = []
    for v in cand:
        d = datetime.fromisoformat(v["available_at"].replace("Z", "+00:00")).astimezone(JST).strftime("%Y/%m/%d")
        print(f"  {v['id']} {d} {v.get('songcount')}曲 {v.get('title')}")
        title = (v.get("title") or "").replace("|", "\\|")   # 表の区切りと混ざらないように
        rows.append(f"| {d} | [{title}](https://www.youtube.com/watch?v={v['id']}) | `{v['id']}` "
                    f"| {v.get('songcount')} | {v.get('topic_id') or ''} |")
    if a.out and cand:
        Path(a.out).write_text(
            "Holodex に曲が登録されているのに、`data/streams.txt` にも `data/excluded.txt` にも無い動画です。\n"
            "歌枠なら（メンバー限定でないことを確かめて）`streams.txt` へ、そうでなければ `excluded.txt` へ足してください。\n"
            "この一覧は更新処理が毎回書き直します。候補が無くなれば閉じます。\n\n"
            "| 日付 | 題名 | 動画ID | 曲数 | Holodex の分類 |\n|---|---|---|---|---|\n" + "\n".join(rows) + "\n",
            encoding="utf-8")


if __name__ == "__main__":
    main()
