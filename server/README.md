# Your own server

With this small server, someone who is **not on your Wi-Fi** can control the app, chat with you and call you. You run it yourself. There is no public one.

It only passes messages on. They are locked on one device and unlocked on the other, with a key that is part of the link you send. The server never gets that key.

```
 phone with the device  ⇄  your server  ⇄  the other person's browser or app
        locked with AES-256-GCM, end to end
```

## Start it

It is one file without dependencies. You need [Node.js](https://nodejs.org) 20 or newer:

```sh
git clone https://github.com/osscv/ble-remote.git
cd ble-remote
PASSWORD='choose something long' node server/relay.mjs
```

or Docker:

```sh
docker build -f server/Dockerfile -t ble-remote-relay .
docker run -d --restart unless-stopped -p 8788:8788 -p 3478:3478/udp -e PASSWORD='choose something long' ble-remote-relay
```

## Give it an address with https

Browsers only unlock messages and use the camera on pages with **https**, and the app refuses addresses outside your home without it. The easiest way is a reverse proxy that gets the certificate by itself. With [Caddy](https://caddyserver.com), this is the whole `Caddyfile`:

```
remote.example.com {
    reverse_proxy 127.0.0.1:8788
}
```

Start the server with `TRUST_PROXY=1 HOST=127.0.0.1` then, so it counts visitors by their real address and is reachable only through the proxy. In Docker leave `HOST` out, as it would close the container off, and publish the port to your own machine only: `-e TRUST_PROXY=1 -p 127.0.0.1:8788:8788`. If you already have a certificate, set `TLS_CERT` and `TLS_KEY` instead and leave the proxy out.

At home, or through a VPN such as WireGuard or Tailscale, plain `http://` works in the **app**. Browsers still need https.

## Use it in the app

1. **Play together → From anywhere → Add a server**: enter the address and password, then **Try it**.
2. Turn **Play together** on and choose **From anywhere**.
3. Send the link. Tell the other person the PIN another way, for example by phone.

You can add several servers and switch between them.

## Settings

Everything is set with environment variables.

| Variable | Default | What it does |
| --- | --- | --- |
| `PORT` | `8788` | Port for the page and the messages |
| `HOST` | all | Address the page and the messages listen on |
| `PASSWORD` | none | What a phone needs to use this server. People who join do not need it. **Set one if the server is on the internet.** |
| `TRUST_PROXY` | off | `1` behind a reverse proxy: takes the visitor's address from `X-Forwarded-For` |
| `TLS_CERT`, `TLS_KEY` | none | Files with your certificate and key, for https without a proxy |
| `STUN_PORT` | `3478` | UDP port that helps two devices find each other for a call; `0` switches it off |
| `PUBLIC_HOST` | from the request | Name or address for calls, if it differs from the page's |
| `TURN_URL` | none | A TURN server for calls between strict networks, e.g. `turn:turn.example.com:3478` |
| `TURN_SECRET` | none | Shared secret of that TURN server (coturn: `static-auth-secret`). Every call then gets its own login that expires. `TURN_USER` and `TURN_PASS` also work, but that login stays the same for everyone. |

**Calls** go straight from device to device. That works in most home networks. Many mobile networks do not allow it, and then you need a TURN server such as [coturn](https://github.com/coturn/coturn). Its login is given only to the phone and to people who entered the PIN. Open the UDP port 3478 in your firewall for STUN. It has to see the visitors' real addresses, so with Docker run it on Linux, not on Docker Desktop.

## Let another AI control it from anywhere

`mcp-bridge.mjs` connects AI programs that start local [MCP](https://modelcontextprotocol.io) servers. Switch on **Play together → Another AI** in the app, tap **Copy the command**, and add it to your assistant:

```json
{
  "mcpServers": {
    "ble-remote": {
      "command": "node",
      "args": ["/path/to/ble-remote/server/mcp-bridge.mjs", "--link", "https://remote.example.com/#…", "--token", "…"]
    }
  }
}
```

On the same Wi-Fi, use `--url http://192.168.1.23:8787/mcp` instead of `--link`, or let the assistant connect to that address directly.

## What the server can and cannot see

| It sees | It does not see |
| --- | --- |
| The internet addresses of the phones and visitors | What is played, who plays, names |
| When and how much is sent | Chat messages, the PIN, the key in the link |
| A room number that is made from the key but does not reveal it | Pictures and sound of a call |

Limits you should know:

- The server can delay messages or drop them, so never rely on a STOP from far away alone. It cannot change them, and a message it kept back or sends again later is refused.
- In a **browser**, the server also delivers the page itself. Whoever runs the server could change that page. Only join in the browser through a server whose owner you trust. The app brings its own code and does not have this weakness.
- In a call, the two devices learn each other's internet address. With a TURN server, that server passes on the (encrypted) picture and sound.
- Whoever has the link can knock, but needs the PIN to get in. After a few wrong PINs the phone makes a new one. **New link** in the app makes the old link useless.
- The server keeps everything in memory only and writes no log of its own. A reverse proxy in front of it may.

## Check it

```sh
node --test server/*.test.mjs
curl https://remote.example.com/info
```
