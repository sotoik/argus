<script setup>
import { computed, onMounted, ref } from "vue";
import { api, timeAgo } from "../api";
import { canEdit } from "../auth";

const props = defineProps({ issueId: { type: String, required: true } });

const issue = ref(null);
const events = ref([]);
const selected = ref(0);
const error = ref("");

const event = computed(() => events.value[selected.value]);

/** Stays as chosen while going through the events. */
const showMinified = ref(false);
const translated = computed(() => event.value?.originalFrames != null);

/** The lines of the stack trace to show. In the original view, a frame without a source map stays as reported. */
const frames = computed(() => {
  const reported = event.value?.payload.exception.frames ?? [];
  if (!translated.value || showMinified.value) {
    return reported.map((frame) => ({ ...frame, note: "" }));
  }
  return reported.map((frame, index) => {
    const original = event.value.originalFrames[index];
    if (!original) return { ...frame, note: "no source map" };
    const isMinifiedName = !original.functionKnown && original.function && !original.function.includes("<anonymous>");
    return { ...original, note: isMinifiedName ? "minified name" : "" };
  });
});

async function load() {
  try {
    [issue.value, events.value] = await Promise.all([api.getIssue(props.issueId), api.listEvents(props.issueId)]);
  } catch (e) {
    error.value = e.message;
  }
}

async function setStatus(status) {
  try {
    issue.value = await api.setIssueStatus(props.issueId, status);
  } catch (e) {
    error.value = e.message;
  }
}

function location(frame) {
  const position = frame.line == null ? "" : `:${frame.line}${frame.column == null ? "" : `:${frame.column}`}`;
  return `${frame.file || "unknown file"}${position}`;
}

onMounted(load);
</script>

<template>
  <p v-if="error" class="error">{{ error }}</p>

  <template v-if="issue">
    <p class="crumbs">
      <RouterLink to="/">Projects</RouterLink> /
      <RouterLink :to="`/projects/${issue.projectId}`">Issues</RouterLink> / #{{ issue.id }}
    </p>

    <div class="detail-head">
      <div>
        <h1><span class="level" :class="issue.level"></span>{{ issue.title }}</h1>
        <p class="muted">{{ issue.culprit || "no stack trace" }}</p>
      </div>
      <div class="actions">
        <span class="badge" :class="issue.status.toLowerCase()">{{ issue.status.toLowerCase() }}</span>
        <template v-if="canEdit">
          <button v-if="issue.status !== 'RESOLVED'" type="button" class="primary" @click="setStatus('RESOLVED')">Resolve</button>
          <button v-if="issue.status !== 'IGNORED'" type="button" @click="setStatus('IGNORED')">Ignore</button>
          <button v-if="issue.status !== 'UNRESOLVED'" type="button" @click="setStatus('UNRESOLVED')">Reopen</button>
        </template>
      </div>
    </div>

    <dl class="stats">
      <div><dt>Events</dt><dd>{{ issue.eventCount }}</dd></div>
      <div><dt>First seen</dt><dd>{{ timeAgo(issue.firstSeen) }}</dd></div>
      <div><dt>Last seen</dt><dd>{{ timeAgo(issue.lastSeen) }}</dd></div>
    </dl>

    <template v-if="event">
      <div class="event-nav">
        <button type="button" :disabled="selected === 0" @click="selected--">Newer</button>
        <span>Event {{ selected + 1 }} of {{ events.length }} · {{ new Date(event.receivedAt).toLocaleString() }}</span>
        <button type="button" :disabled="selected === events.length - 1" @click="selected++">Older</button>
      </div>

      <div class="section-head">
        <h2>Stack trace</h2>
        <div v-if="translated" class="tabs" role="group" aria-label="Stack trace version">
          <button type="button" :class="{ active: !showMinified }" :aria-pressed="!showMinified" @click="showMinified = false">Original</button>
          <button type="button" :class="{ active: showMinified }" :aria-pressed="showMinified" @click="showMinified = true">Minified</button>
        </div>
      </div>
      <p v-if="!frames.length" class="muted">This event has no stack trace.</p>
      <ol v-else class="frames">
        <li v-for="(frame, index) in frames" :key="index">
          <span class="frame-fn">{{ frame.function || "(anonymous)" }}</span>
          <span class="frame-file">{{ location(frame) }}</span>
          <span v-if="frame.note" class="frame-note">{{ frame.note }}</span>
          <code v-if="frame.code" class="frame-code">{{ frame.code }}</code>
        </li>
      </ol>

      <h2>Breadcrumbs</h2>
      <p v-if="!event.payload.breadcrumbs?.length" class="muted">No breadcrumbs were recorded before this event.</p>
      <table v-else class="crumb-table">
        <tbody>
          <tr v-for="(crumb, index) in event.payload.breadcrumbs" :key="index">
            <td class="muted">{{ new Date(crumb.timestamp).toLocaleTimeString() }}</td>
            <td><code>{{ crumb.category }}</code></td>
            <td>{{ crumb.message }}</td>
          </tr>
        </tbody>
      </table>

      <h2>Context</h2>
      <dl class="context">
        <div v-if="event.payload.release"><dt>Release</dt><dd>{{ event.payload.release }}</dd></div>
        <div v-if="event.payload.environment"><dt>Environment</dt><dd>{{ event.payload.environment }}</dd></div>
        <div v-if="event.payload.request?.url"><dt>URL</dt><dd>{{ event.payload.request.url }}</dd></div>
        <div v-if="event.payload.request?.userAgent"><dt>Browser</dt><dd>{{ event.payload.request.userAgent }}</dd></div>
        <div v-for="(value, key) in event.payload.tags" :key="key"><dt>{{ key }}</dt><dd>{{ value }}</dd></div>
      </dl>
    </template>
  </template>
</template>
