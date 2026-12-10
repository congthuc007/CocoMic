FROM node:24-alpine
WORKDIR /opt/cocomic/signaling-server
COPY signaling-server/package.json signaling-server/package-lock.json ./
RUN npm ci --omit=dev
COPY signaling-server/server.mjs ./
COPY web-mic /opt/cocomic/web-mic
USER node
EXPOSE 8080
CMD ["node", "server.mjs"]
