FROM node:22-alpine AS builder

WORKDIR /app

COPY package*.json ./
RUN npm ci

COPY . .

ARG VITE_BACKEND_URL=http://localhost:2000
ARG VITE_ML_API_URL=http://localhost:8000
ARG VITE_ENABLE_LEGACY_PT=false
ENV VITE_BACKEND_URL=$VITE_BACKEND_URL
ENV VITE_ML_API_URL=$VITE_ML_API_URL
ENV VITE_ENABLE_LEGACY_PT=$VITE_ENABLE_LEGACY_PT

RUN npm run build

FROM nginx:1.27-alpine

COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder /app/dist /usr/share/nginx/html

EXPOSE 80

CMD ["nginx", "-g", "daemon off;"]
