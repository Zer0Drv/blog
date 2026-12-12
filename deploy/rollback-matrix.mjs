import { readdir, readFile, appendFile } from 'node:fs/promises'
import { join } from 'node:path'
import { pathToFileURL } from 'node:url'
import { crc32 } from 'node:zlib'
import { selectRelease, verifyRun } from './certify-rollback.mjs'

// This repository uses integer Flyway versions. Never silently skip a new scheme.
export async function latestMigration(directory = 'src/main/resources/db/migration') {
  const files = (await readdir(directory)).filter(name => /^V.*\.sql$/i.test(name))
  const versions = new Map()
  for (const file of files) {
    const version = /^V([1-9]\d*)__.+\.sql$/.exec(file)?.[1]
    if (!version || !Number.isSafeInteger(Number(version)) || versions.has(version)) {
      throw new Error('Invalid or duplicate migration version: ' + file)
    }
    versions.set(version, file)
  }
  if (!versions.size) throw new Error('No Flyway migrations found')
  const version = String(Math.max(...versions.keys()))
  const sql = await readFile(join(directory, versions.get(version)), 'utf8')
  // Flyway checksums each UTF-8 line, excluding the BOM and line separators.
  return { version, checksum: crc32(sql.replace(/^\uFEFF/, '').replace(/[\r\n]/g, '')) | 0 }
}

export async function reviewPairs(matrix, schema, github, notice) {
  const pairs = []
  const seen = new Set()
  const releases = matrix.releases.filter(entry => entry.schema === schema.version)
  const candidates = matrix.candidates ?? []
  if (matrix.schemaVersion !== 1 || !Array.isArray(candidates)) throw new Error('Invalid rollback matrix')
  if (!releases.length) notice('warning', 'No approved rollback certificate for V' + schema.version)
  for (const entry of [...releases, ...candidates]) {
    const pending = candidates.includes(entry)
    if (!/^\d+$/.test(entry.runId) || !/^[0-9a-f]{40}$/.test(entry.sha) ||
        entry.tag !== 'sha-' + entry.sha.slice(0, 8) || seen.has(entry.tag) ||
        entry.schema !== schema.version || entry.schemaChecksum !== schema.checksum ||
        !Array.isArray(entry.frontendShas) || !entry.frontendShas.length ||
        entry.frontendShas.some(sha => !/^[0-9a-f]{40}$/.test(sha))) {
      throw new Error('Invalid, duplicate or stale certificate for V' + schema.version)
    }
    seen.add(entry.tag)
    const path = 'actions/runs/' + entry.runId
    const run = await github(path)
    const page = await github(path + '/jobs?per_page=100')
    if (page.total_count !== page.jobs.length) throw new Error('Incomplete historical job inventory')
    const image = page.jobs.find(job => job.name === 'image' && job.conclusion === 'success')
    if (!image) throw new Error('Successful original image job missing')
    const log = await github('actions/jobs/' + image.id + '/logs', true)
    // Pending pairs are tested only. The deployment selector reads releases exclusively.
    let checked = entry
    if (pending) {
      const pushes = [...log.matchAll(new RegExp(entry.tag + ': digest: (sha256:[a-f0-9]{64}) ', 'g'))]
      if (pushes.length !== 1) throw new Error('Expected one original immutable tag push')
      checked = { ...entry, digest: pushes[0][1] }
    }
    verifyRun(checked, run, page.jobs, log)
    if (pending) notice('notice', 'Candidate ' + checked.tag + ' original push digest ' + checked.digest)
    for (const frontendSha of entry.frontendShas) {
      if (!pending) selectRelease(matrix, entry.tag, frontendSha, { ...schema, failedCount: 0 })
      pairs.push({ backendSha: entry.sha, frontendSha, schema: schema.version, checksum: schema.checksum })
    }
  }
  if (pairs.length > 16) throw new Error('Unexpected rollback matrix size')
  return pairs
}

async function github(path, text = false) {
  const response = await fetch('https://api.github.com/repos/Zer0Drv/blog/' + path, {
    headers: { Authorization: 'Bearer ' + process.env.GH_TOKEN, Accept: 'application/vnd.github+json' },
    signal: AbortSignal.timeout(30000)
  })
  if (!response.ok) throw new Error('Historical evidence unavailable: HTTP ' + response.status)
  return text ? response.text() : response.json()
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const matrix = JSON.parse(await readFile('deploy/certified-releases.json', 'utf8'))
  const include = await reviewPairs(matrix, await latestMigration(), github,
    (level, message) => console.log('::' + level + '::' + message))
  await appendFile(process.env.GITHUB_OUTPUT,
    'hasPairs=' + (include.length > 0) + '\nmatrix=' + JSON.stringify({ include }) + '\n')
}
