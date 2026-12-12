const crypto = require("crypto");
const bcrypt = require("bcryptjs");
const User = require("../models/userModel");

const BCRYPT_ROUNDS = 10;
const isHashed = (value) => /^\$2[aby]\$/.test(value);

// Accounts created before hashing still hold plaintext; they are accepted once
// and upgraded on login. The Java API reads the same BCrypt format.
const passwordMatches = async (candidate, stored) => {
  if (isHashed(stored)) return bcrypt.compare(candidate, stored);
  const a = crypto.createHash("sha256").update(candidate).digest();
  const b = crypto.createHash("sha256").update(stored).digest();
  return crypto.timingSafeEqual(a, b);
};

const isText = (value) => typeof value === "string" && value.length > 0;

// Register User
const registerUser = async (req, res) => {
  try {
    const { name, email, password } = req.body;

    if (!isText(name) || !isText(email) || !isText(password)) {
      return res.status(400).json({ message: "All fields are required" });
    }

    // Check if user already exists
    const existingUser = await User.findOne({ email });
    if (existingUser) {
      return res.status(400).json({ message: "User already exists" });
    }

    // Create new user
    const newUser = new User({
      name,
      email,
      password: await bcrypt.hash(password, BCRYPT_ROUNDS),
    });
    await newUser.save();

    res
      .status(201)
      .json({ message: "User registered successfully", user: newUser });
  } catch (error) {
    res.status(500).json({ message: "Server error", error: error.message });
  }
};

// Login User
const loginUser = async (req, res) => {
  try {
    const { email, password } = req.body;

    if (!isText(email) || !isText(password)) {
      return res
        .status(400)
        .json({ message: "Email and password are required" });
    }

    const user = await User.findOne({ email });

    if (!user || !(await passwordMatches(password, user.password))) {
      return res.status(400).json({ message: "Invalid credentials" });
    }

    if (!isHashed(user.password)) {
      user.password = await bcrypt.hash(password, BCRYPT_ROUNDS);
      await user.save();
    }

    res.status(200).json({ message: "Login successful", user });
  } catch (error) {
    res.status(500).json({ message: "Server error", error: error.message });
  }
};

// Get Single User
const getSingleUser = async (req, res) => {
  try {
    const { userID } = req.body; // Get user by email

    if (!userID) {
      return res.status(400).json({ message: "UserID is required" });
    }

    const user = await User.findById(userID).populate("files");

    if (!user) {
      return res.status(404).json({ message: "User not found" });
    }

    res.status(200).json({ user });
  } catch (error) {
    res.status(500).json({ message: "Server error", error: error.message });
  }
};

module.exports = { registerUser, loginUser, getSingleUser };
