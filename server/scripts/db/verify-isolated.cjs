#!/usr/bin/env node
// M-3 migration runner integration check. Creates only a random /tmp MySQL
// instance and random schemas inside it, then removes the instance in finally.
"use strict";

const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const events = require("node:events");
const fs = require("node:fs");
const net = require("node:net");
const os = require("node:os");
const path = require("node:path");
const { spawn, spawnSync } = require("node:child_process");
const mysql = require("mysql2/promise");

const SERVER_DIR = path.resolve(__dirname, "../..");
const MYSQLD = process.env.MYSQLD || "/usr/local/mysql/bin/mysqld";
const suffix = crypto.randomBytes(6).toString("hex");
const database = `mig_verify_${suffix}`;
const baselineDatabase = `mig_baseline_${suffix}`;
const username = `mig_verify_${suffix}`;
const password = crypto.randomBytes(24).toString("base64url");
const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), "couplecredit-migration-verify-"));
const dataDir = path.join(tempDir, "data");
const socketPath = path.join(tempDir, "mysql.sock");
const pidPath = path.join(tempDir, "mysqld.pid");
const logPath = path.join(tempDir, "mysqld.log");
const migrationDir = path.join(tempDir, "migrations");

let child;
let rootConnection;
let port;

function run(command, args, options = {}) {
  const result = spawnSync(command, args, {
    encoding: "utf8",
    timeout: 30_000,
    ...options
  });
  if (result.error) throw result.error;
  return { code: result.status, stdout: result.stdout || "", stderr: result.stderr || "" };
}

function cli(args, targetDatabase = database) {
  return run(process.execPath, ["scripts/db/migrate.js", ...args], {
    cwd: SERVER_DIR,
    env: {
      ...process.env,
      DB_HOST: "127.0.0.1",
      DB_PORT: String(port),
      DB_USER: username,
      DB_PASSWORD: password,
      DB_NAME: targetDatabase
    }
  });
}

function expectCode(result, expected, label) {
  assert.equal(result.code, expected, `${label}; see command output above`);
}

async function getFreePort() {
  const server = net.createServer();
  await new Promise((resolve, reject) => {
    server.once("error", reject);
    server.listen(0, "127.0.0.1", resolve);
  });
  const value = server.address().port;
  await new Promise((resolve, reject) => server.close((error) => error ? reject(error) : resolve()));
  return value;
}

async function startMysql() {
  port = await getFreePort();
  fs.mkdirSync(dataDir);
  const initialized = run(MYSQLD, [
    "--no-defaults", "--initialize-insecure", `--datadir=${dataDir}`, `--log-error=${logPath}`
  ]);
  assert.equal(initialized.code, 0, `temporary MySQL initialization failed (exit ${initialized.code})`);

  child = spawn(MYSQLD, [
    "--no-defaults",
    `--datadir=${dataDir}`,
    `--socket=${socketPath}`,
    `--pid-file=${pidPath}`,
    `--port=${port}`,
    "--bind-address=127.0.0.1",
    `--log-error=${logPath}`
  ], { stdio: "ignore" });

  for (let attempt = 0; attempt < 60; attempt += 1) {
    try {
      rootConnection = await mysql.createConnection({ socketPath, user: "root", password: "" });
      return;
    } catch (_error) {
      if (child.exitCode !== null || child.signalCode !== null) {
        throw new Error(`temporary MySQL exited before becoming ready (exit ${child.exitCode || child.signalCode})`);
      }
      await new Promise((resolve) => setTimeout(resolve, 500));
    }
  }
  throw new Error("temporary MySQL did not become ready within 30 seconds");
}

async function stopMysql() {
  if (!child || child.exitCode !== null || child.signalCode !== null) return;
  child.kill("SIGTERM");
  await Promise.race([
    events.once(child, "exit"),
    new Promise((resolve) => setTimeout(resolve, 5_000))
  ]);
  if (child.exitCode === null && child.signalCode === null) {
    child.kill("SIGKILL");
    await Promise.race([
      events.once(child, "exit"),
      new Promise((resolve) => setTimeout(resolve, 1_000))
    ]);
  }
}

async function main() {
  assert.ok(fs.existsSync(MYSQLD), `mysqld executable not found at ${MYSQLD}; set MYSQLD to its path`);
  fs.mkdirSync(migrationDir, { recursive: true });
  const firstSql = "CREATE TABLE migrate_probe (id INT PRIMARY KEY);";
  const secondSql = "CREATE INDEX idx_migrate_probe_id ON migrate_probe (id);";
  const firstFile = path.join(migrationDir, "001_probe_table.sql");
  const secondFile = path.join(migrationDir, "002_probe_index.sql");
  fs.writeFileSync(firstFile, firstSql);
  fs.writeFileSync(secondFile, secondSql);

  await startMysql();
  await rootConnection.query(`CREATE DATABASE ${database} CHARACTER SET utf8mb4`);
  await rootConnection.query(`CREATE DATABASE ${baselineDatabase} CHARACTER SET utf8mb4`);
  await rootConnection.query(`CREATE USER '${username}'@'127.0.0.1' IDENTIFIED BY '${password}'`);
  await rootConnection.query(`GRANT ALL PRIVILEGES ON ${database}.* TO '${username}'@'127.0.0.1'`);
  await rootConnection.query(`GRANT ALL PRIVILEGES ON ${baselineDatabase}.* TO '${username}'@'127.0.0.1'`);
  await rootConnection.query("FLUSH PRIVILEGES");

  let result = cli(["status", "--json", "--dir", migrationDir]);
  expectCode(result, 1, "empty database status should report pending migrations");
  assert.equal(JSON.parse(result.stdout).trackingAvailable, false);
  expectCode(cli(["baseline", "--yes", "--dir", migrationDir]), 2, "baseline must reject an empty database");

  expectCode(cli(["apply", "--dry-run", "--dir", migrationDir]), 1, "apply dry-run should remain pending");
  let [rows] = await rootConnection.query(
    "SELECT COUNT(*) AS n FROM information_schema.tables WHERE table_schema = ?", [database]
  );
  assert.equal(Number(rows[0].n), 0, "dry-run unexpectedly created tables");

  expectCode(cli(["apply", "--yes", "--dir", migrationDir]), 0, "apply should complete on the isolated empty database");
  result = cli(["status", "--json", "--dir", migrationDir]);
  expectCode(result, 0, "status should be current after apply");
  assert.equal(JSON.parse(result.stdout).upToDate, true);

  fs.writeFileSync(firstFile, firstSql.replace("INT", "BIGINT"));
  result = cli(["status", "--json", "--dir", migrationDir]);
  expectCode(result, 1, "status should detect checksum drift");
  assert.deepEqual(JSON.parse(result.stdout).drift.map((entry) => entry.version), ["001"]);
  expectCode(cli(["apply", "--yes", "--dir", migrationDir]), 2, "apply must reject drift");
  expectCode(cli(["baseline", "--yes", "--dir", migrationDir]), 2, "baseline must not overwrite drift");
  fs.writeFileSync(firstFile, firstSql);

  fs.renameSync(secondFile, path.join(tempDir, "002_probe_index.sql"));
  fs.writeFileSync(path.join(migrationDir, "003_probe_late.sql"), "CREATE TABLE migrate_probe_late (id INT PRIMARY KEY);");
  result = cli(["status", "--json", "--dir", migrationDir]);
  expectCode(result, 1, "status should report missing history");
  const incomplete = JSON.parse(result.stdout);
  assert.deepEqual(incomplete.pending.map((entry) => entry.version), ["003"]);
  assert.deepEqual(incomplete.missing.map((entry) => entry.version), ["002"]);
  assert.equal(incomplete.upToDate, false);
  expectCode(cli(["apply", "--yes", "--dir", migrationDir]), 2, "apply must reject missing migration history");
  expectCode(cli(["baseline", "--yes", "--dir", migrationDir]), 2, "baseline must reject missing migration history");

  // Seed an already-applied schema. If baseline mistakenly executed migration SQL,
  // the duplicate table/index would fail and this integration check would fail.
  await rootConnection.query(`CREATE TABLE ${baselineDatabase}.migrate_probe (id INT PRIMARY KEY)`);
  await rootConnection.query(`CREATE INDEX idx_migrate_probe_id ON ${baselineDatabase}.migrate_probe (id)`);
  fs.renameSync(path.join(tempDir, "002_probe_index.sql"), secondFile);
  fs.rmSync(path.join(migrationDir, "003_probe_late.sql"));
  expectCode(cli(["baseline", "--yes", "--dir", migrationDir], baselineDatabase), 0, "baseline should register an existing schema");

  const baselineConnection = await mysql.createConnection({
    host: "127.0.0.1", port, user: username, password, database: baselineDatabase
  });
  try {
    [rows] = await baselineConnection.query("SELECT version, method FROM schema_migrations ORDER BY version");
    assert.deepEqual(rows.map((row) => [String(row.version), row.method]), [
      ["001", "baseline"], ["002", "baseline"]
    ]);
  } finally {
    await baselineConnection.end();
  }
  result = cli(["status", "--json", "--dir", migrationDir], baselineDatabase);
  expectCode(result, 0, "baseline status should be current");
  assert.equal(JSON.parse(result.stdout).upToDate, true);

  console.log("PASS: isolated empty-schema guards, apply dry-run/apply/status, drift and missing-history refusal, and baseline without SQL execution.");
}

main()
  .catch((error) => {
    console.error(error && error.message ? error.message : "isolated migration verification failed");
    process.exitCode = 1;
  })
  .finally(async () => {
    if (rootConnection) await rootConnection.end().catch(() => {});
    await stopMysql().catch(() => {});
    fs.rmSync(tempDir, { recursive: true, force: true });
  });
