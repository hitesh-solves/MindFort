import express from 'express';
import path from 'path';
import { fileURLToPath } from 'url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const app = express();
const PORT = Number(process.env.PORT) || 3000;
const HOST = '0.0.0.0';
const staticDir = path.join(__dirname, 'MindFort');

app.use('/api', (_req, res) => {
  res.status(503).json({
    error: 'Spring Boot backend is not running in this static preview environment. Run ./mvnw spring-boot:run locally to connect the Java backend.'
  });
});

app.use(express.static(staticDir));

app.use((_req, res) => {
  res.sendFile(path.join(staticDir, 'index.html'));
});

app.listen(PORT, HOST, () => {
  console.log(`MindFort static server listening on http://${HOST}:${PORT}`);
});
