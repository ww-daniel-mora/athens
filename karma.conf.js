module.exports = function (config) {
  var junitOutputDir = process.env.CIRCLE_TEST_REPORTS || "target/junit"

  config.set({
    // This machine resolves localhost to ::1, while Karma listens on IPv4.
    // Use an explicit IPv4 loopback so Chrome can capture reliably.
    hostname: '127.0.0.1',
    // scripts/karma-playwright-runner.mjs captures the browser explicitly.
    browsers: [],
    basePath: 'target',
    files: ['karma-test.js'],
    frameworks: ['cljs-test'],
    plugins: [
        'karma-cljs-test',
        'karma-junit-reporter'
    ],
    colors: true,
    logLevel: config.LOG_INFO,
    client: {
      args: ['shadow.test.karma.init'],
      singleRun: true,
      // Do NOT relay browser console output back to the Karma server.
      //
      // Every graph transaction emits three nested Telemere trace spans
      // (athens.common.tracing/span around d/transact!), each printing a
      // full DataScript TxReport - the entire schema plus every datom.
      // The suite performs thousands of transactions, and Karma relays
      // each of those console lines over the very same socket.io
      // connection it uses for its own client heartbeat. Under full-suite
      // volume the heartbeat starves, Karma declares the browser
      // disconnected, and - since browserDisconnectTolerance defaults to
      // 0 - aborts the whole run. Reproduced consistently: the run died
      // at ~50 of 225 tests regardless of which tests those were.
      //
      // Test *results* do not travel this path (karma-cljs-test reports
      // them through its own adapter API), so silencing the console relay
      // costs no failure detail. Flip to true when a specific test needs
      // its logging read back, accepting that a full-suite run may abort.
      captureConsole: false
    },
    // Belt and braces: a single missed heartbeat under load should not
    // end the run outright.
    browserDisconnectTolerance: 2,
    // A browser that runs one test gives no sign of life. The tests with random graphs take
    // about 10 seconds each on a slow machine, and the default is 5.
    pingTimeout: 60000,

    // the default configuration
    junitReporter: {
      outputDir: junitOutputDir + '/karma', // results will be saved as outputDir/browserName.xml
      outputFile: undefined, // if included, results will be saved as outputDir/browserName/outputFile
      suite: '' // suite will become the package name attribute in xml testsuite element
    }
  })
}
