const express = require("express");
const { registerUser, loginUser } = require("../controllers/userController");
const retired = require("../utils/retired");

const router = express.Router();

router.post("/register", registerUser);
router.post("/login", loginUser);
router.all("/getUser", retired);

module.exports = router;
