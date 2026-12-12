const File = require("../models/fileModel");
const User = require("../models/userModel");

const MAX_PREDICTIONS = 20000;

// Create a file and insert it into the user's files array
const createFile = async (req, res) => {
  try {
    const { userId, path, report, sleepRating, predictions = [] } = req.body;

    if (!userId || !path || !report) {
      return res.status(400).json({ message: "All fields are required" });
    }

    if (
      !Array.isArray(predictions) ||
      predictions.length > MAX_PREDICTIONS ||
      !predictions.every((stage) => Number.isInteger(stage) && stage >= 0 && stage <= 4)
    ) {
      return res.status(400).json({ message: "Invalid predictions" });
    }

    // Check if user exists
    const user = await User.findById(userId);
    if (!user) {
      return res.status(404).json({ message: "User not found" });
    }

    // Create new file
    const newFile = new File({ path, report, sleepRating, predictions });
    await newFile.save();

    // Add file to user's files array
    user.files.push(newFile._id);
    await user.save();

    res
      .status(201)
      .json({ message: "File uploaded successfully", file: newFile });
  } catch (error) {
    res.status(500).json({ message: "Server error", error: error.message });
  }
};

// Delete a file and remove it from user's files array
const deleteFile = async (req, res) => {
  try {
    const { userId, fileId } = req.body;

    if (!userId || !fileId) {
      return res
        .status(400)
        .json({ message: "User ID and File ID are required" });
    }

    // Find user
    const user = await User.findById(userId);
    if (!user) {
      return res.status(404).json({ message: "User not found" });
    }

    // Only the owner may delete a recording
    if (!user.files.some((id) => id.toString() === fileId)) {
      return res.status(404).json({ message: "File not found" });
    }

    // Find file
    const file = await File.findById(fileId);
    if (!file) {
      return res.status(404).json({ message: "File not found" });
    }

    // Remove file from user's files array
    user.files = user.files.filter((id) => id.toString() !== fileId);
    await user.save();

    // Delete file from database
    await File.findByIdAndDelete(fileId);

    res.status(200).json({ message: "File deleted successfully" });
  } catch (error) {
    res.status(500).json({ message: "Server error", error: error.message });
  }
};

module.exports = { createFile, deleteFile };
