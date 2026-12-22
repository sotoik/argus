<script setup>
import { onMounted, ref } from "vue";
import { api, dsnFor, testPageFor } from "../api";
import { canEdit } from "../auth";

const projects = ref([]);
const name = ref("");
const error = ref("");
const loading = ref(true);
const copiedId = ref(null);
const renaming = ref(null); // { id, name } of the project being renamed
const deletingId = ref(null); // the project waiting for a delete confirmation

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

function startRename(project) {
  deletingId.value = null;
  renaming.value = { id: project.id, name: project.name };
}

function startDelete(project) {
  renaming.value = null;
  deletingId.value = project.id;
}

async function rename() {
  const { id, name: newName } = renaming.value;
  if (!newName.trim()) return;
  error.value = "";
  try {
    const updated = await api.renameProject(id, newName);
    projects.value = projects.value.map((project) => (project.id === id ? updated : project));
    renaming.value = null;
  } catch (e) {
    error.value = e.message;
  }
}

async function remove(project) {
  error.value = "";
  try {
    await api.deleteProject(project.id);
    projects.value = projects.value.filter((other) => other.id !== project.id);
    deletingId.value = null;
  } catch (e) {
    error.value = e.message;
  }
}

const vFocus = { mounted: (element) => element.focus() };

async function copy(project) {
  await navigator.clipboard.writeText(dsnFor(project));
  copiedId.value = project.id;
  setTimeout(() => (copiedId.value = null), 1500);
}

onMounted(load);
</script>

<template>
  <h1>Projects</h1>

  <form v-if="canEdit" class="row" @submit.prevent="create">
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
      <form v-if="renaming?.id === project.id" class="card-head" @submit.prevent="rename">
        <input
          v-model="renaming.name"
          v-focus
          maxlength="100"
          aria-label="Project name"
          @keydown.esc="renaming = null"
        />
        <button type="submit" class="primary" :disabled="!renaming.name.trim()">Save</button>
        <button type="button" @click="renaming = null">Cancel</button>
      </form>
      <div v-else class="card-head">
        <RouterLink :to="`/projects/${project.id}`" class="card-title">{{ project.name }}</RouterLink>
        <button v-if="canEdit" type="button" :aria-label="`Rename ${project.name}`" @click="startRename(project)">Rename</button>
        <button v-if="canEdit" type="button" :aria-label="`Delete ${project.name}`" @click="startDelete(project)">Delete</button>
      </div>
      <div v-if="deletingId === project.id" class="confirm" role="alert">
        <span>Delete {{ project.name }} with all its issues and events? This cannot be undone.</span>
        <button type="button" class="danger" @click="remove(project)">Delete project</button>
        <button type="button" @click="deletingId = null">Cancel</button>
      </div>
      <div class="dsn">
        <code>{{ dsnFor(project) }}</code>
        <button type="button" @click="copy(project)">{{ copiedId === project.id ? "Copied" : "Copy DSN" }}</button>
      </div>
      <p class="card-links">
        <RouterLink :to="`/projects/${project.id}/sourcemaps`">Source maps</RouterLink>
        <a v-if="testPageFor(project)" :href="testPageFor(project)" target="_blank">Send test errors to this project</a>
      </p>
    </li>
  </ul>
</template>
