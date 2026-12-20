"""
Holodex に登録された歌区間から、アプリに同梱する曲リスト songs.json を作る。

方針:
  - 対象の配信は data/streams.txt に並べたもの（奏のチャンネルの歌枠）
  - 曲名・開始秒・終了秒・原曲アーティスト・ジャケットは Holodex の登録をそのまま使う
  - 曲名の表示は Holodex の曲名から次のように整える
      「日本語名 / English」は前半だけ。ただし後半にある [3D Live]・(Short ver.) などの注記は残す
      (feat. …) / (ft. …)、ひらがなだけの読み (うろこ) など、末尾の「 - English」は外す
      (Acapella) / (Short ver.) / [3D Live] のような版の注記は残す
  - YouTube Music で再生できない配信（data/ytm_ng.json）には "yt": true を付ける（アプリは YouTube アプリで流す）
    data/ytm_ng.json が無ければ、全配信に "yt": true を付ける（YouTube アプリだけで流す）

実行方法:
    python tools/build_songs.py
      入力 : data/streams.txt, data/holodex.json（tools/fetch_holodex_songs.py で取得）, data/ytm_ng.json（無くてもよい）
      出力 : app/src/main/assets/songs.json（generated = 作った日時を曲データの版とする）と、要約（標準出力）

依存: 標準ライブラリのみ（Python 3.10 以上）
データの利用条件: Holodex API のデータは Holodex API License（https://docs.holodex.net/#section/LICENSE）に従う。
同ライセンス第4条（Disclaimer of Warranty）のとおり、Holodex のデータは正確性を含め無保証。
"""
import json
import re
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
KANADE = "UCWQtYtq9EOB4-I5P-3fh8lA"
JST = timezone(timedelta(hours=9))
ASCII = r"[\x20-\x7e’‘“”〜～]"                                    # 英題に使われる文字
VERSION = r"[^)]*(ver\.|version|acap+ella|solo|key|live|remix|take|instrumental)"  # 版の注記とみなす括弧の中身
NOTE = r"ver\.|version|acap+ella|remix|take|instrumental"  # 英題側から拾う (..) 注記


def stream_ids() -> list[str]:
    ids = [l.split("#")[0].strip() for l in (ROOT / "data/streams.txt").read_text(encoding="utf-8").splitlines()]
    return [i for i in ids if i]


def display_title(name: str) -> str:
    """Holodex の曲名を表示用に整える"""
    # 英題との区切り: 最初の「 / 」。無ければ「/ 」「 /」「／」のうち後ろが英字だけのもの（ハロ/ハワユ の / は区切りでない）
    m = re.search(r" / ", name) or re.search(r"(\s*/\s+|\s+/\s*|\s*／\s*)(?=" + ASCII + r"+$)", name)
    head, tail = (name[:m.start()], name[m.end():]) if m else (name, "")
    t = head.strip()
    t = re.sub(r"\s*[(（]\s*(feat|ft)\.?\s[^)）]*[)）]", "", t, flags=re.I)   # (feat. …)
    t = re.sub(r"\s+(feat|ft)\.\s.*$", "", t, flags=re.I)                     # 括弧なしの feat. …
    t = re.sub(r"\s*[(（][ぁ-ゖー・\s]+[)）]", "", t)                        # 読み (うろこ)
    if re.search(r"[^\x00-\x7f]", t):
        # 英字だけの括弧（ローマ字読み (Tsukiakari)）は外す。版の注記は残す
        t = re.sub(r"\s*\((?!" + VERSION + r")[\x20-\x7e]+\)", "", t, flags=re.I)
        t = re.sub(r"\s*-\s+[A-Za-z]" + ASCII + r"*$", "", t)                # 末尾の - English
    t = t.strip()
    # 英題側にだけ付いている注記を拾う（例: 奏 / Kanade [3D Live]、ステラ / Stella (Short ver.)）
    for note in re.findall(r"\([^)]*\)|\[[^\]]+\]", tail):
        if note.startswith("(") and not re.search(NOTE, note, re.I):
            continue  # (feat. …) やローマ字の (… SOLO) は拾わない
        if note.lower() not in t.lower():
            t += " " + note
    return t


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    hd = json.loads((ROOT / "data/holodex.json").read_text(encoding="utf-8"))
    ng_file = ROOT / "data/ytm_ng.json"
    # 一覧が無ければ全配信を YouTube アプリで流す（None = 全部）
    ytm_ng = set(json.loads(ng_file.read_text(encoding="utf-8"))["videoIds"]) if ng_file.exists() else None

    rows = []
    for vid in stream_ids():
        v = hd.get(vid)
        if not v or "error" in v:
            raise SystemExit(f"{vid}: data/holodex.json に無い（fetch_holodex_songs.py で取得し直す）")
        if (v.get("channel") or {}).get("id") != KANADE:
            raise SystemExit(f"{vid}: 奏のチャンネルの配信ではない")
        rows.append((datetime.fromisoformat(v["available_at"].replace("Z", "+00:00")).astimezone(JST), v))
    rows.sort(key=lambda r: r[0])

    streams, songs = [], []
    for at, v in rows:
        st = {"videoId": v["id"], "date": at.strftime("%Y/%m/%d"), "title": v["title"], "duration": v["duration"] or 0}
        if ytm_ng is None or v["id"] in ytm_ng:
            st["yt"] = True
        streams.append(st)
        for h in sorted(v["songs"], key=lambda h: h["start"]):
            songs.append({"videoId": v["id"], "title": display_title(h["name"]), "start": h["start"], "end": h["end"],
                          "artist": h.get("original_artist") or "", "art": h.get("art") or ""})

    empty = [s["videoId"] for s in streams if not any(x["videoId"] == s["videoId"] for x in songs)]
    if empty:
        print(f"曲の無い配信: {empty}")
    lens = sorted(s["end"] - s["start"] for s in songs)
    print(f"曲の長さ: 最短{lens[0]}s 中央{lens[len(lens) // 2]}s 最長{lens[-1]}s")

    out = ROOT / "app/src/main/assets/songs.json"
    out.parent.mkdir(parents=True, exist_ok=True)
    # 曲データの版 = 作った日時（日本時間）。アプリの ⓘ とログに出る。
    # 中身が前回と同じなら書き直さない（版が変わるだけのコミットを作らない・アプリに取り直させない）
    old = json.loads(out.read_text(encoding="utf-8")) if out.exists() else {}
    if old.get("streams") == streams and old.get("songs") == songs:
        print(f"変更なし（版 {old.get('generated')} のまま）/ 配信 {len(streams)} / 曲 {len(songs)}")
        return
    generated = datetime.now(JST).strftime("%Y-%m-%d %H:%M")
    out.write_text(json.dumps({"generated": generated, "streams": streams, "songs": songs}, ensure_ascii=False),
                   encoding="utf-8")
    print(f"版 {generated} / 配信 {len(streams)} / 曲 {len(songs)} → {out}")


if __name__ == "__main__":
    main()
