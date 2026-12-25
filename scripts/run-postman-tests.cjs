#!/usr/bin/env node
'use strict';

const fs = require('node:fs');
const path = require('node:path');

const projectDirectory = path.resolve(__dirname, '..');
const demoDirectory = path.join(projectDirectory, '.tools', 'postman');
const savedEnvironmentPath = path.join(demoDirectory, 'PowerConnect.local.postman_environment.json');
const reportPath = path.join(demoDirectory, 'latest-results.json');
class SetupError extends Error {}

function usage() {
  console.log('Usage: node scripts/run-postman-tests.cjs [--folder "exact folder name"] [--environment file] [--collection file]');
  console.log('Default: run the complete local Postman collection and save a sanitized results summary under .tools/postman/.');
}

function readArguments() {
  const options = {
    collection: path.join(projectDirectory, 'postman', 'PowerConnect-Rate-Limiting.postman_collection.json'),
    environment: savedEnvironmentPath
  };
  for (let index = 2; index < process.argv.length; index++) {
    const option = process.argv[index];
    if (option === '--help' || option === '-h') return null;
    if (!['--folder', '--environment', '--collection'].includes(option) || !process.argv[index + 1]) {
      throw new SetupError('Unsupported or incomplete argument. Use --help for the available options.');
    }
    options[option.slice(2)] = process.argv[++index];
  }
  return options;
}

function loadJson(file, label) {
  try {
    return JSON.parse(fs.readFileSync(path.resolve(file), 'utf8').replace(/^\uFEFF/, ''));
  } catch {
    throw new SetupError(`${label} is missing or is not valid JSON. Run scripts/start-postman-demo.ps1 first.`);
  }
}

function run() {
  const options = readArguments();
  if (!options) return usage();
  const collection = loadJson(options.collection, 'The Postman collection');
  const environment = loadJson(options.environment, 'The local Postman environment');
  const values = new Map((environment.values || []).map(entry => [entry.key, entry.value]));
  let target;
  try {
    target = new URL(values.get('baseUrl'));
  } catch {
    throw new SetupError('Set a valid local baseUrl in the Postman environment.');
  }
  if (!['http:', 'https:'].includes(target.protocol) || !['localhost', '127.0.0.1', '[::1]'].includes(target.hostname)) {
    throw new SetupError('This demonstration runner only sends requests to a loopback baseUrl.');
  }
  if (!values.get('adminEmail') || !values.get('adminPassword')) {
    throw new SetupError('Local Admin credentials are empty. Run scripts/start-postman-demo.ps1 first.');
  }

  let newman;
  try {
    newman = require(path.join(demoDirectory, 'node_modules', 'newman'));
  } catch {
    throw new SetupError('Newman is missing. Install it with: npm.cmd install --prefix .tools/postman --no-package-lock --no-save newman');
  }
  fs.mkdirSync(demoDirectory, { recursive: true });
  console.log('Running local rate-limiting requests; tokens, passwords, and request bodies are omitted.');
  const runOptions = {
    collection,
    environment,
    reporters: [],
    timeout: 240000,
    timeoutRequest: 10000,
    timeoutScript: 30000,
    bail: true,
    color: 'off'
  };
  if (options.folder) runOptions.folder = options.folder;
  const emitter = newman.run(runOptions, (error, summary) => {
    try {
      const executions = summary?.run?.executions || [];
      const failures = summary?.run?.failures || [];
      const secretValues = [];
      for (const scope of [environment, summary?.environment?.toJSON?.()]) {
        for (const entry of scope?.values || []) {
          if (['adminPassword', 'accessToken', 'clientKey', 'independentKey'].includes(entry.key) && entry.value) {
            secretValues.push(String(entry.value));
          }
        }
      }
      const safeName = value => {
        let text = String(value || '').slice(0, 240);
        for (const secret of secretValues) text = text.split(secret).join('[redacted]');
        return text.replace(/Bearer\s+\S+/gi, 'Bearer [redacted]');
      };
      const report = {
        recordedAt: new Date().toISOString(),
        collection: safeName(collection.info?.name || 'PowerConnect rate limiting'),
        target: target.origin,
        folder: options.folder || null,
        passed: !error && failures.length === 0 && executions.length > 0,
        totals: {
          requests: summary?.run?.stats?.requests?.total || executions.length,
          assertions: summary?.run?.stats?.assertions?.total || 0,
          failedAssertions: summary?.run?.stats?.assertions?.failed || 0,
          failedRequests: summary?.run?.stats?.requests?.failed || 0
        },
        requests: executions.map(execution => ({
          name: safeName(execution.item?.name),
          method: execution.request?.method || null,
          status: execution.response?.code || null,
          responseMs: execution.response?.responseTime ?? null,
          assertions: (execution.assertions || []).map(assertion => ({
            name: safeName(assertion.assertion),
            passed: !assertion.error,
            skipped: Boolean(assertion.skipped)
          }))
        })),
        failures: failures.map(failure => ({
          request: safeName(failure.source?.name),
          test: safeName(failure.error?.test || failure.error?.name || 'Collection execution failed')
        })),
        runnerError: Boolean(error)
      };
      fs.writeFileSync(reportPath, JSON.stringify(report, null, 2) + '\n', { mode: 0o600 });

      if (summary?.environment?.toJSON) {
        const updated = summary.environment.toJSON();
        const secretKeys = new Set(['adminPassword', 'accessToken', 'clientKey', 'independentKey']);
        for (const entry of updated.values || []) {
          if (secretKeys.has(entry.key)) entry.type = 'secret';
        }
        updated.name = 'PowerConnect - Local demo';
        updated._postman_variable_scope = 'environment';
        fs.writeFileSync(savedEnvironmentPath, JSON.stringify(updated, null, 2) + '\n', { mode: 0o600 });
      }
      for (const request of report.requests) console.log(`${request.status || 'ERR'}  ${request.name}`);
      console.log(`${report.passed ? 'PASS' : 'FAIL'}: ${report.totals.requests} requests, ${report.totals.assertions} assertions, ${report.totals.failedAssertions} failed assertions.`);
      console.log('Sanitized report: .tools/postman/latest-results.json');
      if (!report.passed) {
        console.error('Check the failed request and test names in the summary. Verify the local services and existing Admin password before retrying.');
        process.exitCode = 1;
      }
    } catch {
      console.error('Unable to save the local results or environment. Check write access to .tools/postman/.');
      process.exitCode = 1;
    }
  });
  // No console reporter: collection request bodies and login responses contain secrets.
  emitter.on('console', () => {});
}

try {
  run();
} catch (error) {
  console.error(error instanceof SetupError ? error.message : 'Unable to start the collection runner. Check the collection and local Newman installation.');
  process.exitCode = 1;
}
