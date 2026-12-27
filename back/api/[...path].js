import { createApp } from "../src/app.js";
import { createDb } from "../src/db.js";

let app;

export default async function handler(req, res) {
  try {
    if (!app) {
      app = createApp({
        db: createDb(),
        token: process.env.API_KEY || "",
      });
    }
    await app(req, res);
  } catch (error) {
    console.error("init error:", error?.stack ?? error);
    if (!res.writableEnded) {
      res.statusCode = 500;
      res.setHeader("Content-Type", "application/json; charset=utf-8");
      res.end(JSON.stringify({ ok: false, error: "internal_error" }));
    }
  }
}
