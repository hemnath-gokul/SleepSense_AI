const express = require("express");
const multer = require("multer");
const cors = require("cors");
const fs = require("fs");
const path = require("path");
const mongoose = require("mongoose");
const userRoutes = require("./routes/userRoutes");
const fileRoutes = require("./routes/fileRoutes");
const connectDB = require("./config/db");

connectDB();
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
const uploadDir = path.join(__dirname, "uploads");
fs.mkdirSync(uploadDir, { recursive: true });
app.use("/uploads", express.static(uploadDir));

// Set storage engine for Multer
const storage = multer.diskStorage({
  destination: (req, file, cb) => {
    cb(null, uploadDir);
  },
  filename: (req, file, cb) => {
    cb(null, Date.now() + path.extname(file.originalname)); // Rename file with timestamp
  },
});

// Initialize Upload
const upload = multer({ storage });

// Upload Endpoint
app.post("/upload", upload.single("file"), (req, res) => {
  if (!req.file) {
    return res.status(400).json({ error: "No file uploaded" });
  }
  const filePath = path.resolve(req.file.path).replace(/\\/g, "/");
  res.json({ file_path: filePath, url: `/uploads/${req.file.filename}` });
});

// Healthcheck Endpoint
app.get("/health", (req, res) => {
  const isConnected = mongoose.connection.readyState === 1;
  res.status(isConnected ? 200 : 503).json({
    status: isConnected ? "ok" : "degraded",
    db: isConnected ? "connected" : "disconnected",
  });
});

// Start Server
const PORT = process.env.PORT || 2000;
app.listen(PORT, () => {
  console.log(`Server running on http://localhost:${PORT}`);
});
