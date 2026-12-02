FROM node:22-alpine AS build
WORKDIR /app
COPY package*.json ./
RUN npm ci
COPY . .
RUN npm run build

FROM node:22-alpine
WORKDIR /app
ENV NODE_ENV=production
ENV TZ=Africa/Gaborone
COPY package*.json ./
RUN npm ci --omit=dev
COPY --from=build /app/dist ./dist
COPY migrations ./migrations
COPY admin ./admin
EXPOSE 3000
# Runs pending migrations, then starts the API
CMD ["sh", "-c", "node dist/src/migrate.js && node dist/src/server.js"]
