/**
 * VICE security audit configuration for OMEGA.
 * Keeps strict scanning on all production code while suppressing synthetic
 * secret fixtures inside automated test suites and build caches.
 */
module.exports = {
  transformFinding(finding) {
    const file = String(finding?.file || finding?.location || '').replace(/\\/g, '/');
    if (
      file.includes('/tests/') ||
      file.startsWith('tests/') ||
      file.includes('/src/test/') ||
      file.includes('__pycache__') ||
      file.includes('.pytest_cache') ||
      file.includes('/target/')
    ) {
      return null;
    }
    return finding;
  },
};
