FROM node:20.18.1-bookworm-slim
WORKDIR /project
ENV NEXT_TELEMETRY_DISABLED=1
COPY package*.json ./
COPY apps/citizen-web/package.json apps/citizen-web/
COPY apps/officer-web/package.json apps/officer-web/
RUN npm ci --no-audit --no-fund
COPY apps apps
COPY libs/portal libs/portal
COPY eslint.config.mjs ./
ARG APP
RUN npm run build -w "$APP"
WORKDIR /project/apps/$APP
USER node
CMD ["npm", "start"]
