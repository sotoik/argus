<script setup>
import { onMounted, ref } from "vue";
import { api, dsnFor } from "../api";

const projects = ref([]);
const name = ref("");
const error = ref("");
const loading = ref(true);
const copiedId = ref(null);

async function load() {
  try {
    projects.value = await api.listProjects();
  } catch (e) {
    error.value = e.message;
  } finally {
    loading.value = false;
  }
}

async function create() {
  if (!name.value.trim()) return;
  error.value = "";
  try {
    projects.value.push(await api.createProject(name.value));
    name.value = "";
  } catch (e) {
    error.value = e.message;
  }
}

async function copy(project) {
  await navigator.clipboard.writeText(dsnFor(project));
  copiedId.value = project.id;
  setTimeout(() => (copiedId.value = null), 1500);
}

onMounted(load);
</script>

<template>
  <h1>Projects</h1>

  <form class="row" @submit.prevent="create">
    <input v-model="name" placeholder="New project name" maxlength="100" aria-label="New project name" />
    <button type="submit" class="primary" :disabled="!name.trim()">Create project</button>
  </form>
  <p v-if="error" class="error">{{ error }}</p>

  <p v-if="loading" class="muted">Loading…</p>
  <p v-else-if="projects.length === 0" class="empty">
    No projects yet. Create one to get a DSN for the SDK.
  </p>

  <ul class="cards">
    <li v-for="project in projects" :key="project.id" class="card">
      <RouterLink :to="`/projects/${project.id}`" class="card-title">{{ project.name }}</RouterLink>
      <div class="dsn">
        <code>{{ dsnFor(project) }}</code>
        <button type="button" @click="copy(project)">{{ copiedId === project.id ? "Copied" : "Copy DSN" }}</button>
      </div>
    </li>
  </ul>
</template>
