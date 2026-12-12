const express = require("express");
const cors = require("cors");
const mongoose = require("mongoose");
const userRoutes = require("./routes/userRoutes");
const fileRoutes = require("./routes/fileRoutes");
const retired = require("./utils/retired");

const app = express();

// Enable CORS (Allow frontend to communicate with backend)
const rawOrigins = (process.env.ALLOWED_ORIGINS || "*").trim();
const corsOptions =
  rawOrigins === "*"
    ? {}
    : {
        origin: rawOrigins
          .split(",")
          .map((o) => o.trim())
          .filter(Boolean),
      };
app.use(cors(corsOptions));
// A full night of stage predictions exceeds the 100 KB default.
app.use(express.json({ limit: "1mb" }));

app.use("/user", userRoutes);
app.use("/files", fileRoutes);
app.use(["/upload", "/uploads"], retired);

// Healthcheck Endpoint
app.get("/health", (req, res) => {
  const isConnected = mongoose.connection.readyState === 1;
  res.status(isConnected ? 200 : 503).json({
    status: isConnected ? "ok" : "degraded",
    db: isConnected ? "connected" : "disconnected",
  });
});

module.exports = app;
