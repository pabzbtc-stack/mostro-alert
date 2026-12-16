<p align="center"><img src="docs/icono.png" width="160" alt="Icono de Mostro Alert"></p>

# Mostro Alert

App Android de uso personal que revisa cada pocos minutos las órdenes pendientes de
[Mostro](https://github.com/MostroP2P) publicadas en relays de Nostr (eventos kind 38383, NIP-69)
y avisa con una notificación cuando aparece una orden nueva que cumple tus filtros.

## Instalar
1. Abre la release **latest** del repositorio desde el móvil (con tu sesión de GitHub iniciada)
   y descarga `MostroAlert.apk`.
2. Ábrelo y permite "instalar apps de fuentes desconocidas" si Android lo pide.
3. En la app: permite las notificaciones, pulsa **Permitir funcionar en segundo plano**,
   ajusta los filtros, activa **Alertas activadas** y pulsa **Guardar**.

Cada APK nuevo se instala encima del anterior sin perder los ajustes.

## Filtros
- **Tipo**: "Venden BTC" son órdenes donde tú compras; "Compran BTC" son órdenes donde tú vendes.
- **Monedas**: códigos ISO separados por comas (EUR, USD, ARS…).
- **Prima**: porcentaje sobre el precio de mercado.
- **Importe**: en la moneda fiat; una orden con rango coincide si se solapa con tu rango.
- **Métodos de pago / Nodos**: palabras clave separadas por comas; basta con que coincida una.

La primera revisión solo memoriza las órdenes que ya existen; a partir de ahí avisa de las nuevas.

## Cómo funciona
- `NostrClient` abre un WebSocket a cada relay y pide `{"kinds":[38383],"#s":["pending"],"#y":["mostro"]}`.
- `Checker` quita duplicados, aplica `Filters` y notifica las órdenes no vistas.
- `Scheduler` usa `AlarmManager.setExactAndAllowWhileIdle` para repetir la revisión cada N minutos.

`ordenes_mostro.py` es un script de prueba que lista las órdenes desde el ordenador.
