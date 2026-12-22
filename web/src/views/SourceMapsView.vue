<script setup>
import { computed, onMounted, ref } from "vue";
import { api, dsnFor, timeAgo } from "../api";
import { canEdit } from "../auth";

const props = defineProps({ projectId: { type: String, required: true } });

const project = ref(null);
const releases = ref([]);
const newKey = ref("");
const confirming = ref(false);
const copied = ref(false);
const error = ref("");
const loading = ref(true);

const snippet = computed(
  () => `// vite.config.js
import { argusSourcemaps } from "argus-sdk/vite";

export default defineConfig({
  plugins: [
    argusSourcemaps({
      dsn: "${dsnFor(project.value)}",
      release: "1.0.0", // change it with every deploy
    }),
  ],
});`,
);

async function load() {
  try {
    [project.value, releases.value] = await Promise.all([
      api.getProject(props.projectId),
      api.listSourceMaps(props.projectId),
    ]);
  } catch (e) {
    error.value = e.message;
  } finally {
    loading.value = false;
  }
}

async function createKey() {
  error.value = "";
  try {
    newKey.value = (await api.createUploadKey(props.projectId)).key;
    project.value.uploadKeySet = true;
    confirming.value = false;
  } catch (e) {
    error.value = e.message;
  }
}

async function copyKey() {
  await navigator.clipboard.writeText(newKey.value);
  copied.value = true;
  setTimeout(() => (copied.value = false), 1500);
}

function size(bytes) {
  return bytes < 1024 * 1024 ? `${Math.max(1, Math.round(bytes / 1024))} KB` : `${(bytes / 1024 / 1024).toFixed(1)} MB`;
}

onMounted(load);
</script>

<template>
  <p class="crumbs">
    <RouterLink to="/">Projects</RouterLink> /
    <RouterLink :to="`/projects/${projectId}`">{{ project?.name ?? "…" }}</RouterLink> / Source maps
  </p>
  <h1>Source maps</h1>
  <p class="muted">
    Production code is squashed, so its stack traces are hard to read. With source maps, Argus can find the original
    file and line.
  </p>
  <p v-if="error" class="error">{{ error }}</p>
  <p v-if="loading" class="muted">Loading…</p>

  <template v-if="project">
    <h2>1. Upload key</h2>
    <div class="panel">
      <template v-if="newKey">
        <p>
          Copy this key now, it is not shown again. Set it as <code>ARGUS_UPLOAD_KEY</code> where your site is built,
          and keep it out of your code.
        </p>
        <div class="dsn">
          <code>{{ newKey }}</code>
          <button type="button" @click="copyKey">{{ copied ? "Copied" : "Copy key" }}</button>
        </div>
      </template>
      <template v-else-if="project.uploadKeySet">
        <p>This project has an upload key. If you lost it, make a new one.</p>
        <div v-if="confirming" class="confirm" role="alert">
          <span>Replace the key? Builds that use the old one can no longer upload.</span>
          <button type="button" class="danger" @click="createKey">Replace key</button>
          <button type="button" @click="confirming = false">Cancel</button>
        </div>
        <button v-else-if="canEdit" type="button" @click="confirming = true">Replace key</button>
      </template>
      <template v-else>
        <p>A secret that lets your build send source maps to this project.</p>
        <button v-if="canEdit" type="button" class="primary" @click="createKey">Create upload key</button>
      </template>
    </div>

    <h2>2. Vite plugin</h2>
    <div class="panel"><pre class="snippet">{{ snippet }}</pre></div>

    <h2>Uploaded releases</h2>
    <p v-if="releases.length === 0" class="empty">Nothing uploaded yet. It happens on every production build.</p>
    <table v-else class="data-table">
      <thead>
        <tr><th>Release</th><th>Files</th><th>Size</th><th>Uploaded</th></tr>
      </thead>
      <tbody>
        <tr v-for="release in releases" :key="release.release">
          <td><code>{{ release.release }}</code></td>
          <td>{{ release.files }}</td>
          <td>{{ size(release.bytes) }}</td>
          <td>{{ timeAgo(release.uploadedAt) }}</td>
        </tr>
      </tbody>
    </table>
  </template>
</template>
