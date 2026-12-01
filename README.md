# ServerHelp (Paper 26.3 · Java 25)

Modo administrador temporal (`/admin`) y tickets de ayuda con chat privado (`/helpop`).

## Compilar
Necesitas **JDK 25** y **Gradle** (o abrir la carpeta en IntelliJ IDEA, que lo hace solo):

    gradle build

El jar queda en `build/libs/ServerHelp-1.0.0.jar`. Copialo a `plugins/` del servidor.
Si Gradle no resuelve `26.3.build.+`, cambia esa linea en `build.gradle.kts` por la build
exacta que aparece en https://papermc.io/downloads/paper (ej. `26.3.build.242-stable`).

## /admin
* Solo jugadores de `admin-whitelist` (config.yml). Sin permisos ni op previo.
* Al entrar: se guarda en disco inventario, armadura, mano secundaria, enderchest, XP, vida, hambre,
  efectos, gamemode, vuelo y ubicacion; el jugador queda limpio, recibe op y ve sobre la barra de vida
  `⚠ ESTÁS EN MODO ADMINISTRADOR ⚠`.
* Al volver a escribir `/admin`: se restaura todo y se quita el op (si ya era op antes, lo conserva).
* Seguridad: si el admin se desconecta, el servidor se apaga o se cae, el estado se restaura
  al salir / al apagar / en el siguiente join. Los datos viven en `plugins/ServerHelp/data/admins/`.
* En modo admin: no se pierde inventario al morir, no se tiran ni recogen items (configurable),
  y cada comando queda en `logs/admin/AAAA-MM-DD.log`.
* `/admin reload` recarga config.yml y messages.yml.

## /helpop
* Jugador: `/helpop <mensaje>` abre un ticket. `/helpop close` lo cierra.
* Helper (lista `helpers`, `admin-whitelist` o permiso `serverhelp.helpop.staff`):
  `/helpop list`, `/helpop accept [id]`, `/helpop close [id]`.
* Al aceptar un ticket se abre un **chat privado**: lo que escriban jugador y helper normalmente
  solo lo ven ellos dos, hasta que alguien haga `/helpop close`.
* Todo queda en `plugins/ServerHelp/logs/helpop/AAAA-MM-DD_ticket-0001_Jugador.log`.
* Si el helper se desconecta, el ticket vuelve a la cola. Si el jugador se desconecta, se cierra.
  Los tickets sin atender caducan (`ticket-timeout-minutes`).

## Archivos
* `config.yml` listas, cooldown, restricciones del modo admin, retencion de logs.
* `messages.yml` todos los textos (MiniMessage).
