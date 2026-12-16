"""Prueba de datos: lista las órdenes pendientes de Mostro publicadas en relays de Nostr.
Uso: pip install websockets && python ordenes_mostro.py [relay ...]
"""
import asyncio, json, sys, time
import websockets

RELAYS = sys.argv[1:] or ["wss://relay.mostro.network", "wss://nos.lol", "wss://relay.damus.io"]
FILTRO = {"kinds": [38383], "#s": ["pending"], "#y": ["mostro"], "limit": 1000}

async def consultar(url):
    try:
        async with websockets.connect(url, open_timeout=15) as ws:
            await ws.send(json.dumps(["REQ", "mostro", FILTRO]))
            eventos = []
            while True:
                msg = json.loads(await asyncio.wait_for(ws.recv(), 20))
                if msg[0] != "EVENT":
                    return eventos
                eventos.append(msg[2])
    except Exception as e:
        print(f"[aviso] {url}: {e!r}", file=sys.stderr)
        return []

def etiquetas(ev):
    return {t[0]: t[1:] for t in ev["tags"] if t}

async def main():
    resultados = await asyncio.gather(*(consultar(u) for u in RELAYS))
    ordenes = {}
    for evs in resultados:
        for ev in evs:
            clave = (ev["pubkey"], etiquetas(ev)["d"][0])
            if clave not in ordenes or ev["created_at"] > ordenes[clave]["created_at"]:
                ordenes[clave] = ev
    ahora = time.time()
    filas = []
    for ev in ordenes.values():
        t = etiquetas(ev)
        if float(t.get("expires_at", ["inf"])[0]) < ahora:
            continue
        fa = t["fa"]
        importe = fa[0] if len(fa) == 1 else f"{fa[0]}-{fa[1]}"
        pm = ", ".join(t.get("pm", []))
        nodo = t["y"][1] if len(t["y"]) > 1 else ev["pubkey"][:8]
        filas.append((t["f"][0], t["k"][0], importe, t.get("premium", ["0"])[0], pm, nodo))
    filas.sort()
    print(f"{len(filas)} órdenes pendientes\n")
    print(f"{'MONEDA':6} {'TIPO':4} {'IMPORTE':>13} {'PRIMA':>5}  {'NODO':22} MÉTODOS DE PAGO")
    for f, k, imp, pr, pm, nodo in filas:
        print(f"{f:6} {k:4} {imp:>13} {pr:>4}%  {nodo[:22]:22} {pm[:60]}")

asyncio.run(main())
