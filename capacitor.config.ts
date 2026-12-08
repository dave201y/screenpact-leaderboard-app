import type { CapacitorConfig } from "@capacitor/cli";

const config: CapacitorConfig = {
  appId: "com.screenpact.app",
  appName: "ScreenPact",
  webDir: "dist",
  server: {
    url: "http://127.0.0.1:8443",
    cleartext: true,
  },
};

export default config;
