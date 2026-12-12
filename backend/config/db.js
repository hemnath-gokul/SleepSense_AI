const mongoose = require("mongoose");

const connectDB = async () => {
  const mongoUri =
    process.env.MONGO_URI || "mongodb://localhost:27017/sleepdb_legacy";
  try {
    await mongoose.connect(mongoUri);
    console.log("Connected to DB!");
  } catch (error) {
    console.error("MongoDB connection error:", error.message);
    setTimeout(connectDB, 5000);
  }
};

module.exports = connectDB;
