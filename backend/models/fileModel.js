const mongoose = require("mongoose");
const { reportForDisplay } = require("../utils/reportSafety");

const fileSchema = new mongoose.Schema(
  {
    path: {
      type: String,
    },
    report: {
      type: String,
    },
    predictions: [{ type: Number }],
    sleepRating: {
      type: String,
    },
  },
  {
    timestamps: true,
  }
);

// Every API response serializes through here; the stored report is unchanged.
fileSchema.set("toJSON", {
  transform: (_doc, ret) => {
    if ("report" in ret) ret.report = reportForDisplay(ret.report);
    return ret;
  },
});

const File = mongoose.model("File", fileSchema);
module.exports = File;
