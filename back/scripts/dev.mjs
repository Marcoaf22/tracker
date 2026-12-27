import http from "node:http";
import handler from "../api/[...path].js";

const port = Number(process.env.PORT || 3000);

const server = http.createServer((req, res) => {
  handler(req, res).catch((error) => {
    console.error(error);
    if (!res.writableEnded) {
      res.statusCode = 500;
      res.setHeader("Content-Type", "application/json; charset=utf-8");
      res.end(JSON.stringify({ ok: false, error: "internal_error" }));
    }
  });
});

server.listen(port, "127.0.0.1", () => {
  console.log(`Backend local en http://127.0.0.1:${port}`);
});
