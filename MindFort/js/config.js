// MindFort configuration.
// Connects exclusively to the MindFort Spring Boot backend.
// - When served directly by Spring Boot (port 8080 or deployed origin), uses same-origin '/api'.
// - When opened from file:// or a local static dev server (e.g. port 3000, 5500, 63342), targets Spring Boot on port 8080.
(() => {
  const proto = window.location.protocol;
  const host = window.location.hostname;
  const port = window.location.port;

  if (proto === 'file:') {
    window.MINDFORT_API_BASE = 'http://localhost:8080/api';
  } else if ((host === 'localhost' || host === '127.0.0.1') && port !== '' && port !== '8080') {
    window.MINDFORT_API_BASE = `${proto}//${host}:8080/api`;
  } else {
    window.MINDFORT_API_BASE = '/api';
  }
})();
