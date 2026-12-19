const express = require("express");
const retired = require("../utils/retired");

const router = express.Router();

router.use(retired);

module.exports = router;
