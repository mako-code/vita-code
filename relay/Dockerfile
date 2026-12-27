FROM node:26-alpine
WORKDIR /relay
COPY package.json ./
COPY src ./src
USER node
EXPOSE 8787
CMD ["node", "src/node.js"]
