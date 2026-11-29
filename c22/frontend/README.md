# SmartStock frontend

## Run

```sh
npm install
npm run dev
```

`npm run build` runs the strict TypeScript project check and creates a Vite
production build.

## Layout

The router mounts `AppLayout` as a parent route with all 12 Prompt 22 paths.
Page bodies are placeholders until their feature workflows are implemented.
The signed-in user and store are intentionally not hardcoded; the layout
currently receives no user until the authentication flow is connected.
