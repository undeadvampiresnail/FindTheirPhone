// node test/local.js: a server at http://127.0.0.1:8799 for the app's ServerTest.
import { startServer } from './fake.js';

const mf = startServer((message) => {
  console.log(message);
  return 200;
}, { port: 8799 });
console.log(`Ready at ${await mf.ready}`);
