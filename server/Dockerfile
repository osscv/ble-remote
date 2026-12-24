# Build it from the folder above this one, because the page comes from there:
#   docker build -f server/Dockerfile -t ble-remote-relay .
FROM node:22-alpine
WORKDIR /relay
COPY server/relay.mjs ./
COPY core/src/main/resources/lan ./page
USER node
EXPOSE 8788/tcp 3478/udp
CMD ["node", "relay.mjs"]
