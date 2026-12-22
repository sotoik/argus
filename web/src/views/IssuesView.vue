<script setup>
import { onMounted, onUnmounted, ref, watch } from "vue";
import { api, timeAgo } from "../api";

const props = defineProps({ projectId: { type: String, required: true } });

const FILTERS = [
  { label: "Unresolved", value: "UNRESOLVED" },
  { label: "Resolved", value: "RESOLVED" },
  { label: "Ignored", value: "IGNORED" },
  { label: "All", value: "" },
];

const issues = ref([]);
const status = ref("UNRESOLVED");
const error = ref("");
const loading = ref(true);
let timer;

async function load() {
  try {
    issues.value = await api.listIssues(props.projectId, status.value);
    error.value = "";
  } catch (e) {
    error.value = e.message;
  } finally {
    loading.value = false;
  }
}

watch(status, load);
onMounted(() => {
  load();
  // Polling keeps the list fresh for now. Replace with SSE when the live tail is built.
  timer = setInterval(load, 5000);
});
onUnmounted(() => clearInterval(timer));
</script>

<template>
  <p class="crumbs"><RouterLink to="/">Projects</RouterLink> / Issues</p>
  <h1>Issues</h1>

  <div class="tabs" role="tablist">
    <button
      v-for="filter in FILTERS"
      :key="filter.value"
      type="button"
      role="tab"
      :aria-selected="status === filter.value"
      :class="{ active: status === filter.value }"
      @click="status = filter.value"
    >
      {{ filter.label }}
    </button>
  </div>

  <p v-if="error" class="error">{{ error }}</p>
  <p v-if="loading" class="muted">Loading…</p>
  <p v-else-if="issues.length === 0" class="empty">
    Nothing here. Send an error with the SDK and it shows up within a few seconds.
  </p>

  <ul class="issues">
    <li v-for="issue in issues" :key="issue.id">
      <RouterLink :to="`/issues/${issue.id}`" class="issue">
        <span class="level" :class="issue.level" :title="issue.level"></span>
        <span class="issue-main">
          <span class="issue-title">{{ issue.title }}</span>
          <span class="issue-culprit">{{ issue.culprit || "no stack trace" }}</span>
        </span>
        <span class="issue-count">{{ issue.eventCount }}</span>
        <span class="issue-seen">{{ timeAgo(issue.lastSeen) }}</span>
      </RouterLink>
    </li>
  </ul>
</template>
