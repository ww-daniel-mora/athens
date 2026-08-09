#!/usr/bin/env node

/**
 * Find re-frame subscription anti-patterns
 *
 * Identifies subscriptions called outside of Reagent components
 * (reactive contexts), which causes memory leaks and non-reactive behavior.
 */

import { execSync } from 'child_process';
import { readFileSync } from 'fs';

const COMPONENT_INDICATORS = ['component', 'view', '-el', 'render', 'page', 'modal', 'widget'];
const HANDLER_INDICATORS = ['handler', 'handle-', 'on-', 'auto-complete', 'process-', 'callback', 'listener', 'write-'];

function findSubscribeCalls(filePath) {
  try {
    const output = execSync(
      `grep -n "subscribe" "${filePath}" | grep -v "^[[:space:]]*;"`,
      { encoding: 'utf8' }
    ).trim();
    
    return output.split('\n').filter(Boolean).map(line => {
      const match = line.match(/^(\d+):(.*)/);
      if (match && /(subscribe\s*\[|@\(.*subscribe)/.test(match[2])) {
        return { line: parseInt(match[1]), content: match[2] };
      }
      return null;
    }).filter(Boolean);
  } catch {
    return [];
  }
}

function findContainingFunction(lineNum, fileContent) {
  const lines = fileContent.split('\n');
  
  for (let i = lineNum - 1; i >= 0; i--) {
    const match = lines[i].match(/^\(defn\s+([a-zA-Z0-9\-_?!]+)/);
    if (match) {
      return { name: match[1], startLine: i + 1 };
    }
  }
  return null;
}

function analyzeFunction(fnDef, fileContent) {
  const lines = fileContent.split('\n');
  const startIdx = fnDef.startLine - 1;
  const body = lines.slice(startIdx, Math.min(startIdx + 30, lines.length)).join('\n');
  
  const hasHiccup = /\[:<>|\[:>|\[:[a-z]|\[:f>/.test(body);
  const nameIsComponent = COMPONENT_INDICATORS.some(i => fnDef.name.toLowerCase().includes(i));
  const nameIsHandler = HANDLER_INDICATORS.some(i => fnDef.name.toLowerCase().includes(i));
  
  if (hasHiccup || (nameIsComponent && !nameIsHandler)) {
    return { type: 'component', problematic: false };
  }
  
  return { type: 'handler', problematic: true };
}

function analyzeFile(filePath) {
  console.log(`\n${'='.repeat(80)}`);
  console.log(`Analyzing: ${filePath}`);
  console.log('='.repeat(80));
  
  const subscribeCalls = findSubscribeCalls(filePath);
  
  if (subscribeCalls.length === 0) {
    console.log('✓ No subscription calls found.');
    return;
  }
  
  console.log(`\nFound ${subscribeCalls.length} subscription call(s)\n`);
  
  const fileContent = readFileSync(filePath, 'utf8');
  const results = [];
  
  for (const call of subscribeCalls) {
    const fn = findContainingFunction(call.line, fileContent);
    
    if (!fn) {
      results.push({ line: call.line, function: 'unknown', problematic: true });
      continue;
    }
    
    const analysis = analyzeFunction(fn, fileContent);
    results.push({ line: call.line, function: fn.name, ...analysis });
  }
  
  const problematic = results.filter(r => r.problematic);
  const safe = results.filter(r => !r.problematic);
  
  if (problematic.length > 0) {
    console.log(`❌ Found ${problematic.length} PROBLEMATIC subscription(s):\n`);
    problematic.forEach(({ line, function: fn, type }) => {
      console.log(`  Line ${line}: ${fn} (${type})`);
    });
  }
  
  if (safe.length > 0) {
    console.log(`\n✓ Found ${safe.length} safe subscription(s) (in components):\n`);
    safe.forEach(({ line, function: fn }) => {
      console.log(`  Line ${line}: ${fn}`);
    });
  }
  
  console.log('\n' + '='.repeat(80));
  console.log(`Summary: ${problematic.length} problematic, ${safe.length} safe, ${results.length} total`);
  console.log('='.repeat(80) + '\n');
}

const path = process.argv[2];
if (!path) {
  console.error('Usage: node scripts/find-subscription-antipatterns.mjs <file>');
  process.exit(1);
}

analyzeFile(path);
