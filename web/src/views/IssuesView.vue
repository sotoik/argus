<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, timeAgo } from "../api";

const props = defineProps({ projectId: { type: String, required: true } });

const FILTERS = [
  { label: "Unresolved", value: "UNRESOLVED" },
  { label: "Resolved", value: "RESOLVED" },
  { label: "Ignored", value: "IGNORED" },
  { label: "All", value: "ALL" },
];

const route = useRoute();
const router = useRouter();

// The filters live in the URL, so Back from an issue returns to the same list
// and a filtered list can be shared as a link.
const status = computed(() =>
  FILTERS.some((filter) => filter.value === route.query.status) ? route.query.status : "UNRESOLVED",
);
const query = computed(() => String(route.query.q ?? ""));
const page = computed(() => Math.max(1, Number.parseInt(route.query.page, 10) || 1));

const project = ref(null);
const result = ref({ items: [], total: 0, size: 25 });
const search = ref(query.value);
const error = ref("");
const projectError = ref(""); // kept apart: every successful refresh clears `error`
const loading = ref(true);
const pageCount = computed(() => Math.max(1, Math.ceil(result.value.total / result.value.size)));

let pollTimer;
let searchTimer;
let latestRequest = 0;

/** Changing the status or the search goes back to page 1, unless a page is given. */
function show(changes) {
  const next = { status: status.value, q: query.value, page: 1, ...changes };
  router.replace({
    query: {
      status: next.status === "UNRESOLVED" ? undefined : next.status,
      q: next.q || undefined,
      page: next.page > 1 ? next.page : undefined,
    },
  });
}

async function load() {
  const request = ++latestRequest;
  try {
    const loaded = await api.listIssues(props.projectId, {
      status: status.value === "ALL" ? "" : status.value,
      q: query.value,
      page: page.value - 1,
    });
    // A slow answer for an earlier filter must not replace a newer one.
    if (request !== latestRequest) return;
    result.value = loaded;
    error.value = "";
    // The last page can empty out while it is open, for example when its issues get resolved.
    if (page.value > pageCount.value) show({ page: pageCount.value });
  } catch (e) {
    if (request === latestRequest) error.value = e.message;
  } finally {
    if (request === latestRequest) loading.value = false;
  }
}

async function loadProject() {
  try {
    project.value = await api.getProject(props.projectId);
  } catch (e) {
    projectError.value = e.message;
  }
}

function onSearchInput() {
  clearTimeout(searchTimer);
  searchTimer = setTimeout(() => show({ q: search.value.trim() }), 250);
}

watch([status, query, page], load);
onMounted(() => {
  loadProject();
  load();
  // Polling keeps the list fresh for now. Replace with SSE when the live tail is built.
  pollTimer = setInterval(load, 5000);
});
onUnmounted(() => {
  clearInterval(pollTimer);
  clearTimeout(searchTimer);
  latestRequest++; // drop answers that arrive after leaving the page
});
</script>

<template>
  <p class="crumbs"><RouterLink to="/">Projects</RouterLink> / {{ project?.name ?? "…" }}</p>
  <h1>{{ project ? `${project.name} issues` : "Issues" }}</h1>

  <div class="filters">
    <div class="tabs" role="tablist">
      <button
        v-for="filter in FILTERS"
        :key="filter.value"
        type="button"
        role="tab"
        :aria-selected="status === filter.value"
        :class="{ active: status === filter.value }"
        @click="show({ status: filter.value })"
      >
        {{ filter.label }}
      </button>
    </div>
    <input
      v-model="search"
      type="search"
      maxlength="200"
      placeholder="Search title or location"
      aria-label="Search issues"
      @input="onSearchInput"
    />
  </div>

  <p v-if="projectError || error" class="error">{{ projectError || error }}</p>
  <p v-if="loading" class="muted">Loading…</p>
  <p v-else-if="!projectError && !error && result.items.length === 0" class="empty">
    <template v-if="query">No issues match “{{ query }}” here.</template>
    <template v-else>Nothing here. Send an error with the SDK and it shows up within a few seconds.</template>
  </p>

  <ul class="issues">
    <li v-for="issue in result.items" :key="issue.id">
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

  <nav v-if="pageCount > 1" class="pager" aria-label="Pages">
    <button type="button" :disabled="page <= 1" @click="show({ page: page - 1 })">Previous</button>
    <span>Page {{ page }} of {{ pageCount }} · {{ result.total }} issues</span>
    <button type="button" :disabled="page >= pageCount" @click="show({ page: page + 1 })">Next</button>
  </nav>
</template>
