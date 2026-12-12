/**
 * This API cannot tell who is calling, so it must not serve or change
 * recordings. The Spring Boot API replaces these routes.
 */
const retired = (_req, res) =>
  res.status(410).json({
    message: "This endpoint has been retired. Use the SleepSense Java API.",
  });

module.exports = retired;
