import type { CapacitorConfig } from "@capacitor/cli";

const offlineDemo = process.env.VITE_SCREENPACT_OFFLINE_DEMO === "true";

const config: CapacitorConfig = {
  appId: "com.screenpact.app",
  appName: "ScreenPact",
  webDir: offlineDemo ? "dist-ssr" : "dist",
  ...(offlineDemo ? {} : { server: { url: "http://127.0.0.1:8443", cleartext: true } }),
};

export default config;
