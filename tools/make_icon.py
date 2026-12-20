"""
アプリ／通知アイコンの形を作る（奏のヘアリボン＋波形クリップを八分音符に見立てる）。
実行: python tools/make_icon.py preview.png  → 3通りの配色のプレビューPNG。
      res/drawable の pathData はこのモジュールの pathdata(ribbon_cut / clip / mono) から生成した。
依存: Python 3.10+, shapely, matplotlib
"""
# 奏のヘアリボン（片側に2つの輪＋長い垂れ）＋波形クリップを八分音符に見立てたアイコン
# 垂れ＝符の棒、2つの輪＝旗、根元に玉。クリップは結び目に重ね、リボンとの間に隙間を空ける
import math, sys
from shapely.geometry import Polygon
from shapely.ops import unary_union
from shapely import affinity
import matplotlib; matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.patches import Polygon as MP

def rnd(p, r=0.25): return p.buffer(-r, join_style=1).buffer(r, join_style=1)

K = (13.2, 8.0)                      # 結び目
s = 0.072; ox, oy = K[0] - 232 * s, K[1] - 160 * s
def R(x, y): return (ox + x * s, oy + y * s)   # 設定資料の拡大図の座標 → アイコン座標
def qb(p0, c, p1, n=12):
    return [((1-t)**2*p0[0]+2*(1-t)*t*c[0]+t*t*p1[0], (1-t)**2*p0[1]+2*(1-t)*t*c[1]+t*t*p1[1]) for t in [i/n for i in range(n+1)]]
def bulge(p0, p1, k):
    # p0→p1 の辺を外側へ k だけふくらませる制御点
    mx, my = (p0[0]+p1[0])/2, (p0[1]+p1[1])/2; dx, dy = p1[0]-p0[0], p1[1]-p0[1]; L = math.hypot(dx, dy)
    return (mx + k*dy/L, my - k*dx/L)
def loop(a, b, ka, kb, kend):
    # 結び目→a（外側へふくらむ）→b（端はわずかにへこむ）→結び目
    pts = qb(K, bulge(K, a, ka), a) + qb(a, bulge(a, b, kend), b)[1:] + qb(b, bulge(b, K, kb), K)[1:]
    return rnd(Polygon(pts), 0.15)
def fold(a, b, frac=0.78, w=0.32):
    # 輪の中央に折り目の細い切れ込み（結び目側から端の手前まで）
    m = ((a[0]+b[0])/2, (a[1]+b[1])/2); e = (K[0]+(m[0]-K[0])*frac, K[1]+(m[1]-K[1])*frac)
    from shapely.geometry import LineString
    st = (K[0]+(m[0]-K[0])*0.25, K[1]+(m[1]-K[1])*0.25)
    return LineString([st, e]).buffer(w/2)
UA, UB = R(270, 55), R(305, 105)
LA, LB = R(325, 148), R(310, 205)
upper = loop(UA, UB, 0.9, 0.6, -0.4).difference(fold(UA, UB))
lower = loop(LA, LB, 0.7, 0.7, -0.4).difference(fold(LA, LB))
stem = Polygon([(12.4, 7.6), (14.0, 7.6), (14.0, 18.6), (12.4, 18.6)])
knot = Polygon([(K[0] + 0.95 * math.cos(t / 20 * 2 * math.pi), K[1] + 0.85 * math.sin(t / 20 * 2 * math.pi)) for t in range(20)])
head = affinity.rotate(affinity.scale(Polygon([(math.cos(t / 40 * 2 * math.pi), math.sin(t / 40 * 2 * math.pi)) for t in range(40)]), 3.5, 2.45), -22, origin=(0, 0))
head = affinity.translate(head, 10.3, 18.7)
ribbon = unary_union([upper, lower, stem, knot, head])

# 波形クリップ（上下に尖りのあるギザギザ）
top = [(0, 0), (.10, -.15), (.18, -.55), (.26, -.12), (.36, -1.0), (.46, -.2), (.56, -.65), (.64, -.15), (.74, -.45), (.84, -.1), (1, 0)]
bot = [(.86, .15), (.76, .5), (.66, .12), (.55, .8), (.45, .18), (.34, .9), (.25, .15), (.16, .45), (.08, .1)]
x0, x1, cy, amp = 7.6, 14.6, 8.1, 2.6
clip = Polygon([(x0 + (x1 - x0) * u, cy + amp * v) for u, v in top + bot])
clip = affinity.rotate(clip, -8, origin=K)

ribbon_cut = ribbon.difference(clip.buffer(0.45))
mono = unary_union([ribbon_cut, clip])

def polys(g): return list(g.geoms) if hasattr(g, "geoms") else [g]
def pathdata(g):
    out = ""
    for p in polys(g):
        for ring in [p.exterior] + list(p.interiors):
            c = list(ring.coords)[:-1]
            out += "M" + " L".join("%.2f,%.2f" % q for q in c) + "Z"
    return out

if __name__ == "__main__":
    fig, axs = plt.subplots(1, 3, figsize=(9, 3))
    RED, GOLD, BG = "#B8323A", "#D9B47A", "#FFF3E0"
    cases = [(BG, [(ribbon_cut, RED), (clip, GOLD)]), ("#202020", [(mono, "white")]), ("#FFB74D", [(mono, "white")])]
    for ax, (bg, layers) in zip(axs, cases):
        ax.set_xlim(0, 24); ax.set_ylim(24, 0); ax.set_aspect("equal"); ax.axis("off")
        ax.add_patch(plt.Rectangle((0, 0), 24, 24, color=bg))
        for g, col in layers:
            for p in polys(g):
                ax.add_patch(MP(list(p.exterior.coords), color=col, lw=0))
                for h in p.interiors: ax.add_patch(MP(list(h.coords), color=bg, lw=0))
    plt.savefig(sys.argv[1], dpi=120, bbox_inches="tight")
