import { initializeStudioAuth, supabase } from "./auth.js";

const sidebar = document.querySelector("#sidebar");
const scrim = document.querySelector("#scrim");
const menuButton = document.querySelector("#menuButton");
const pageContent = document.querySelector("#pageContent");
const breadcrumb = document.querySelector("#breadcrumb");
const nav = document.querySelector("#navigation");

let studio = { role: null, userId: null, email: null };
const roleLabels = { super_admin: "Super Admin", moderator: "Moderator", creator: "Creator" };
const pageMeta = {
  overview: ["Overview", "YOUR CONTROL ROOM", "Good to see you.", "Your OAFLIX workspace at a glance."],
  library: ["Content Library", "YOUR CATALOGUE", "Content Library", "Browse titles already in the OAFLIX catalogue."],
  upload: ["Upload Content", "CREATOR WORKSPACE", "Bring a new story to OAFLIX.", "Create a submission and prepare it for review."],
  reviews: ["Submission Reviews", "MODERATION QUEUE", "Review submissions.", "Inspect creator work and record review decisions."],
  publishing: ["Publishing", "RELEASE CONTROL", "Plan what goes live.", "Publish approved titles to the OAFLIX Viewer catalogue."],
  media: ["Media Library", "YOUR ASSETS", "Every asset, organised.", "Manage private artwork and video assets."],
  learn: ["OAFLIX LEARN", "LEARNING STUDIO", "Build something worth learning.", "Courses, modules, lessons and certificates."],
  creators: ["Creators & Users", "PEOPLE & ACCESS", "Manage your creative network.", "View Studio membership and access."],
  analytics: ["Analytics", "PLATFORM INSIGHTS", "Understand your audience.", "Live engagement data from OAFLIX Viewer."],
  archive: ["Archive & Restore", "CONTENT PRESERVATION", "Keep the catalogue clean. Keep history safe.", "Preserve titles and their engagement history."],
  settings: ["Settings", "WORKSPACE CONTROL", "Studio settings.", "Workspace identity and access status."]
};

const escapeHtml = value => String(value ?? "").replace(/[&<>"']/g, char => ({
  "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;"
}[char]));
const dateLabel = value => value ? new Date(value).toLocaleDateString(undefined, { day: "numeric", month: "short", year: "numeric" }) : "—";
const moneylessNumber = value => Number(value || 0).toLocaleString();

function closeMenu() {
  sidebar.classList.remove("open");
  scrim.classList.remove("show");
}
menuButton.addEventListener("click", () => {
  sidebar.classList.toggle("open");
  scrim.classList.toggle("show");
});
scrim.addEventListener("click", closeMenu);

function setActivePage(key) {
  breadcrumb.textContent = pageMeta[key]?.[0] || "Overview";
  nav.querySelectorAll("[data-page]").forEach(button => {
    const active = button.dataset.page === key;
    button.classList.toggle("active", active);
    if (active) button.setAttribute("aria-current", "page");
    else button.removeAttribute("aria-current");
  });
  closeMenu();
}

function heading(key, action = "") {
  const meta = pageMeta[key];
  return `<div class="page-heading"><div><div class="eyebrow">${meta[1]}</div><h1>${meta[2]}</h1><p>${meta[3]}</p></div>${action}</div>`;
}
function notice(title, body, tag = "LIVE") {
  return `<div class="notice"><span class="notice-icon">✦</span><div><strong>${escapeHtml(title)}</strong><p>${escapeHtml(body)}</p></div><span class="notice-tag">${tag}</span></div>`;
}
function panelEmpty(title, body) {
  return `<div class="panel"><div class="empty-state"><div class="empty-art">◌</div><strong>${escapeHtml(title)}</strong><p>${escapeHtml(body)}</p></div></div>`;
}
function table(headers, rows, emptyText = "Nothing to show yet.") {
  if (!rows.length) return panelEmpty("Nothing here yet", emptyText);
  return `<div class="panel table-panel"><div class="table-scroll"><table class="studio-table"><thead><tr>${headers.map(h => `<th>${h}</th>`).join("")}</tr></thead><tbody>${rows.join("")}</tbody></table></div></div>`;
}
function footer() {
  return '<footer class="footer-note">OAFLIX STUDIO <span>BUILT FOR THE NEXT FRAME.</span></footer>';
}
function setPageHtml(key, content) {
  setActivePage(key);
  pageContent.innerHTML = heading(key) + content + footer();
}
function showError(error) {
  console.error("OAFLIX Studio:", error);
  const message = error?.message || "Something went wrong. Please try again.";
  const node = document.querySelector("#studioToast");
  if (node) {
    node.textContent = message;
    node.hidden = false;
  } else {
    const toast = document.createElement("div");
    toast.id = "studioToast";
    toast.className = "studio-toast";
    toast.setAttribute("role", "status");
    toast.textContent = message;
    document.body.append(toast);
    setTimeout(() => toast.remove(), 5000);
  }
}

async function countRows(tableName, filters = []) {
  let query = supabase.from(tableName).select("*", { count: "exact", head: true });
  for (const [method, args] of filters) query = query[method](...args);
  const { count, error } = await query;
  if (error) throw error;
  return count || 0;
}

async function loadOverview() {
  setPageHtml("overview", '<div class="section-heading"><div><h2>Platform snapshot</h2><p>Live figures from your OAFLIX database.</p></div><span class="muted-label">LIVE DATA</span></div><div class="stat-grid" id="overviewStats"><article class="stat-card"><strong>…</strong><small>Loading live data</small></article></div><div class="dashboard-grid"><article class="panel activity-panel"><div class="panel-heading"><div><h2>Recent submissions</h2><p>Latest creator activity</p></div><button class="text-button" data-go="reviews">Open reviews ↗</button></div><div id="recentSubmissions" class="empty-state">Loading…</div></article><article class="panel quick-panel"><div class="panel-heading"><div><h2>Quick actions</h2><p>Workspace shortcuts</p></div></div><button class="quick-action" data-go="upload"><span class="quick-icon red">⇧</span><span><strong>Create a submission</strong><small>Add a title for review</small></span><b>›</b></button><button class="quick-action" data-go="reviews"><span class="quick-icon">◷</span><span><strong>Review queue</strong><small>Check pending submissions</small></span><b>›</b></button><button class="quick-action" data-go="library"><span class="quick-icon">▤</span><span><strong>Browse catalogue</strong><small>View OAFLIX titles</small></span><b>›</b></button></article></div>');
  try {
    const isAdmin = studio.role === "super_admin";
    const [titles, pending, creators, views] = await Promise.all([
      countRows("movies", [["eq", ["is_published", true]]]),
      countRows("movie_submissions", [["eq", ["status", "pending"]]]),
      countRows("studio_memberships", [["eq", ["role", "creator"]], ["eq", ["status", "active"]]]),
      countRows("movie_views")
    ]);
    const stats = [
      ["Published titles", titles, "OAFLIX Viewer catalogue"],
      ["In review", pending, "Awaiting a decision"],
      ["Active creators", isAdmin ? creators : "—", isAdmin ? "Approved Studio accounts" : "Admin-only metric"],
      ["Total views", isAdmin ? views : "—", isAdmin ? "Viewer engagement" : "Admin-only metric"]
    ];
    document.querySelector("#overviewStats").innerHTML = stats.map(([label, value, hint]) =>
      `<article class="stat-card"><div class="stat-top"><span>${label}</span><span class="stat-icon">◈</span></div><strong>${moneylessNumber(value)}</strong><small>${hint}</small></article>`
    ).join("");
    let recentQuery = supabase.from("movie_submissions").select("id,title,producer,status,created_at").order("created_at", { ascending: false }).limit(5);
    if (studio.role === "creator") recentQuery = recentQuery.eq("publisher_id", studio.userId);
    let recent = [];
    if (studio.role === "moderator") {
      const { data: assigned, error: assignmentError } = await supabase.from("studio_submission_assignments").select("submission_id").eq("moderator_id", studio.userId);
      if (assignmentError) throw assignmentError;
      const ids = (assigned || []).map(item => item.submission_id);
      if (ids.length) {
        const { data, error } = await recentQuery.in("id", ids);
        if (error) throw error;
        recent = data || [];
      }
    } else {
      const { data, error } = await recentQuery;
      if (error) throw error;
      recent = data || [];
    }
    document.querySelector("#recentSubmissions").innerHTML = recent?.length
      ? recent.map(item => `<div class="activity-row"><div><strong>${escapeHtml(item.title)}</strong><small>${escapeHtml(item.producer)} · ${dateLabel(item.created_at)}</small></div><span class="status-pill ${escapeHtml(item.status)}">${escapeHtml(item.status)}</span></div>`).join("")
      : '<div class="empty-art">◌</div><strong>No submissions yet</strong><p>New creator submissions will appear here.</p>';
  } catch (error) {
    document.querySelector("#overviewStats").innerHTML = '<div class="notice"><strong>Could not load platform metrics</strong><p>Check database access and try refreshing.</p></div>';
    showError(error);
  }
}

async function loadLibrary() {
  setPageHtml("library", '<div class="section-heading"><div><h2>OAFLIX catalogue</h2><p>Published and upcoming titles available to your role.</p></div><button class="button button-primary" data-go="upload">＋ New submission</button></div><div id="libraryRows">Loading catalogue…</div>');
  const { data, error } = await supabase.from("movies")
    .select("id,title,producer,status,is_published,moderation_status,created_at,views_count,likes_count")
    .order("created_at", { ascending: false }).limit(100);
  if (error) { showError(error); document.querySelector("#libraryRows").innerHTML = panelEmpty("Catalogue unavailable", error.message); return; }
  const rows = (data || []).map(movie => `<tr><td><strong>${escapeHtml(movie.title)}</strong><small>${escapeHtml(movie.producer || "—")}</small></td><td>${escapeHtml(movie.status || "—")}</td><td><span class="status-pill ${movie.is_published ? "approved" : "draft"}">${movie.is_published ? "Published" : "Unpublished"}</span></td><td>${moneylessNumber(movie.views_count)}</td><td>${dateLabel(movie.created_at)}</td></tr>`);
  document.querySelector("#libraryRows").innerHTML = table(["TITLE","TYPE","VISIBILITY","VIEWS","ADDED"], rows, "No catalogue titles are available to this account yet.");
}

async function loadUpload() {
  setPageHtml("upload", notice("Create a submission", "You can save metadata as a draft or send it to the review queue. Video and artwork transfer is not enabled until the private R2 upload service is provisioned.") + `
    <form class="panel studio-form" id="submissionForm">
      <div class="form-grid">
        <label>Title<input name="title" required maxlength="160" placeholder="Film or programme title"></label>
        <label>Producer<input name="producer" required maxlength="120" placeholder="Producer or studio"></label>
        <label>Director<input name="director" maxlength="120" placeholder="Director (optional)"></label>
        <label>Runtime (minutes)<input name="runtime_minutes" type="number" min="1" max="1000" placeholder="e.g. 95"></label>
        <label class="wide">Synopsis<textarea name="synopsis" rows="4" maxlength="5000" placeholder="Tell viewers what this story is about…"></textarea></label>
        <label>Genres<input name="genres" placeholder="Drama, Comedy, Action"></label>
        <label>Content rating<input name="content_rating" maxlength="20" placeholder="e.g. 13+"></label>
      </div>
      <div class="form-actions"><button class="button button-secondary" type="button" data-save-draft>Save draft</button><button class="button button-primary" type="submit" disabled title="Video and cover upload are not available until private media storage is enabled">Submit for review</button></div>
      <p class="form-hint">Draft metadata saves to OAFLIX. Submitting for review stays locked until both the video and cover artwork can be uploaded securely.</p>
      <p class="auth-message" id="submissionMessage" role="status"></p>
    </form>`);
  const form = document.querySelector("#submissionForm");
  async function saveSubmission(status) {
    const values = Object.fromEntries(new FormData(form).entries());
    const title = values.title.trim();
    const producer = values.producer.trim();
    if (!title || !producer) { document.querySelector("#submissionMessage").textContent = "Title and producer are required."; return; }
    const payload = {
      publisher_id: studio.userId, title, producer, synopsis: values.synopsis || "",
      director: values.director || null,
      runtime_minutes: values.runtime_minutes ? Number(values.runtime_minutes) : null,
      genres: (values.genres || "").split(",").map(v => v.trim()).filter(Boolean),
      content_rating: values.content_rating || null,
      status
    };
    const { error } = await supabase.from("movie_submissions").insert(payload);
    if (error) { document.querySelector("#submissionMessage").textContent = error.message; return; }
    document.querySelector("#submissionMessage").textContent = status === "draft" ? "Draft saved successfully." : "Submission sent for review.";
    form.reset();
  }
  form.querySelector("[data-save-draft]").addEventListener("click", () => saveSubmission("draft"));
  form.addEventListener("submit", event => { event.preventDefault(); });
}

async function loadReviews() {
  setPageHtml("reviews", '<div class="section-heading"><div><h2>Review queue</h2><p>Pending submissions and their current status.</p></div><span class="muted-label">SECURE REVIEW</span></div><div id="reviewRows">Loading submissions…</div>');
  let query = supabase.from("movie_submissions").select("id,title,producer,synopsis,genres,status,created_at,publisher_id,poster_path,video_path").order("created_at", { ascending: false }).limit(100);
  if (studio.role === "creator") query = query.eq("publisher_id", studio.userId);
  if (studio.role === "moderator") {
    const { data: assignments, error: assignmentError } = await supabase.from("studio_submission_assignments").select("submission_id").eq("moderator_id", studio.userId);
    if (assignmentError) throw assignmentError;
    const ids = (assignments || []).map(item => item.submission_id);
    if (!ids.length) {
      document.querySelector("#reviewRows").innerHTML = panelEmpty("No assigned submissions", "Your assigned review queue is currently empty.");
      return;
    }
    query = query.in("id", ids);
  }
  const { data, error } = await query;
  if (error) { showError(error); document.querySelector("#reviewRows").innerHTML = panelEmpty("Review queue unavailable", error.message); return; }
  const rows = (data || []).map(item => {
    const mediaReady = Boolean(item.poster_path && item.video_path);
    const actions = studio.role === "super_admin" && ["pending", "rejected"].includes(item.status)
      ? `${mediaReady ? `<button class="mini-action" data-review="approved" data-id="${item.id}">Approve & publish</button>` : '<span class="form-hint">Video + cover required</span>'}<button class="mini-action danger" data-review="rejected" data-id="${item.id}">Reject</button>`
      : "";
    return `<tr><td><strong>${escapeHtml(item.title)}</strong><small>${escapeHtml(item.producer)} · ${dateLabel(item.created_at)}</small></td><td>${escapeHtml(item.status)}</td><td>${escapeHtml((item.genres || []).join(", ") || "—")}</td><td>${actions || "—"}</td></tr>`;
  });
  document.querySelector("#reviewRows").innerHTML = table(["SUBMISSION","STATUS","GENRES","ACTION"], rows, "There are no submissions visible to your account.");
}

async function reviewSubmission(id, decision) {
  const notes = decision === "rejected" ? prompt("Reason for rejection (required):") : prompt("Admin notes (optional):") || "";
  if (decision === "rejected" && !notes?.trim()) return;
  const { error } = await supabase.rpc("admin_review_movie_submission", {
    p_submission_id: id, p_decision: decision,
    p_release_at: decision === "approved" ? new Date().toISOString() : null,
    p_admin_notes: notes || null
  });
  if (error) { showError(error); return; }
  await loadReviews();
}

async function loadPublishing() {
  setPageHtml("publishing", '<div class="section-heading"><div><h2>Approved catalogue titles</h2><p>Publish or unpublish approved titles in OAFLIX Viewer.</p></div></div><div id="publishingRows">Loading…</div>');
  const { data, error } = await supabase.from("movies")
    .select("id,title,producer,is_published,moderation_status,created_at")
    .eq("moderation_status", "approved").order("created_at", { ascending: false }).limit(100);
  if (error) { showError(error); document.querySelector("#publishingRows").innerHTML = panelEmpty("Publishing unavailable", error.message); return; }
  const rows = (data || []).map(movie => `<tr><td><strong>${escapeHtml(movie.title)}</strong><small>${escapeHtml(movie.producer || "—")}</small></td><td><span class="status-pill ${movie.is_published ? "approved" : "draft"}">${movie.is_published ? "Live" : "Not published"}</span></td><td>${dateLabel(movie.created_at)}</td><td>${studio.role === "super_admin" ? `<button class="mini-action" data-publish="${movie.is_published ? "off" : "on"}" data-id="${movie.id}">${movie.is_published ? "Unpublish" : "Publish"}</button>` : "Admin only"}</td></tr>`);
  document.querySelector("#publishingRows").innerHTML = table(["TITLE","STATUS","CREATED","ACTION"], rows, "No approved titles are ready to publish.");
}

async function togglePublish(id, publish) {
  const { error } = await supabase.from("movies").update({
    is_published: publish, status: publish ? "released" : "upcoming", updated_at: new Date().toISOString()
  }).eq("id", id);
  if (error) { showError(error); return; }
  await loadPublishing();
}

async function loadCreators() {
  if (studio.role !== "super_admin") { setPageHtml("creators", panelEmpty("Super Admin access required", "Only a Studio Super Admin can view and manage Studio membership.")); return; }
  setPageHtml("creators", '<div class="section-heading"><div><h2>Studio membership</h2><p>Grant Studio roles to existing OAFLIX accounts. Viewer roles remain unchanged.</p></div></div><div id="creatorRows">Loading members…</div>');
  const [accountsResult, membershipsResult] = await Promise.all([
    supabase.rpc("admin_list_accounts"),
    supabase.from("studio_memberships").select("user_id,role,status,created_at")
  ]);
  if (accountsResult.error) throw accountsResult.error;
  if (membershipsResult.error) throw membershipsResult.error;
  const membershipMap = new Map((membershipsResult.data || []).map(item => [item.user_id, item]));
  const rows = (accountsResult.data || []).map(account => {
    const member = membershipMap.get(account.user_id);
    const ownAccount = account.user_id === studio.userId;
    const role = member ? roleLabels[member.role] || member.role : "No Studio access";
    const status = member?.status || "not added";
    let actions = "—";
    if (!ownAccount && member?.role !== "super_admin") {
      actions = member?.status === "active"
        ? `<button class="mini-action" data-member-role="creator" data-user="${account.user_id}">Creator</button><button class="mini-action" data-member-role="moderator" data-user="${account.user_id}">Moderator</button><button class="mini-action danger" data-member-status="suspended" data-user="${account.user_id}">Suspend</button>`
        : `<button class="mini-action" data-member-role="creator" data-user="${account.user_id}">Add / restore Creator</button><button class="mini-action" data-member-role="moderator" data-user="${account.user_id}">Add / restore Moderator</button>`;
    }
    return `<tr><td><strong>${escapeHtml(account.email || account.user_id.slice(0, 8))}</strong><small>Viewer role: ${escapeHtml(account.role || "viewer")}</small></td><td>${escapeHtml(role)}</td><td><span class="status-pill ${status === "active" ? "approved" : status === "suspended" ? "rejected" : "draft"}">${escapeHtml(status)}</span></td><td>${actions}</td></tr>`;
  });
  document.querySelector("#creatorRows").innerHTML = table(["OAFLIX ACCOUNT","STUDIO ROLE","ACCESS","MANAGE"], rows, "No OAFLIX accounts are available.");
}

async function changeMembership(userId, role, status = "active") {
  const payload = { user_id: userId, role, status, created_by: studio.userId, updated_at: new Date().toISOString() };
  const { error } = await supabase.from("studio_memberships").upsert(payload, { onConflict: "user_id" });
  if (error) { showError(error); return; }
  await loadCreators();
}
async function changeMembershipStatus(userId, status) {
  const { error } = await supabase.from("studio_memberships").update({ status, updated_at: new Date().toISOString() }).eq("user_id", userId);
  if (error) { showError(error); return; }
  await loadCreators();
}

async function loadAnalytics() {
  setPageHtml("analytics", '<div class="section-heading"><div><h2>Viewer engagement</h2><p>Metrics returned by the existing OAFLIX analytics service.</p></div></div><div id="analyticsBody">Loading analytics…</div>');
  const rpc = studio.role === "super_admin" ? "admin_dashboard_analytics" : "publisher_dashboard_analytics";
  const { data, error } = await supabase.rpc(rpc);
  if (error) { showError(error); document.querySelector("#analyticsBody").innerHTML = panelEmpty("Analytics unavailable", error.message); return; }
  const stats = studio.role === "super_admin"
    ? [["Views", data.total_views], ["Likes", data.total_likes], ["Reminders", data.total_reminders], ["Published titles", data.published_titles]]
    : [["Views", data.total_views], ["Likes", data.total_likes], ["Submissions", data.total_submissions], ["Published titles", data.published_titles]];
  const top = data.top_movies || [];
  document.querySelector("#analyticsBody").innerHTML =
    `<div class="stat-grid">${stats.map(([label,value]) => `<article class="stat-card"><div class="stat-top"><span>${label}</span></div><strong>${moneylessNumber(value)}</strong><small>Current totals</small></article>`).join("")}</div>` +
    table(["TOP TITLE","VIEWS","LIKES","REMINDERS"], top.map(item => `<tr><td><strong>${escapeHtml(item.title)}</strong></td><td>${moneylessNumber(item.views)}</td><td>${moneylessNumber(item.likes)}</td><td>${moneylessNumber(item.reminders)}</td></tr>`), "Engagement will appear when Viewer activity is recorded.");
}

function loadUnavailable(key) {
  const messages = {
    media: ["Private media storage is not ready", "The Cloudflare account currently has R2 disabled. No bucket or upload Worker has been provisioned. This area will activate after R2 is enabled without adding a paid plan."],
    learn: ["OAFLIX LEARN backend is not connected yet", "Course, lesson, assessment and certificate tables still need to be built and secured."],
    archive: ["Archive workflow is not enabled yet", "Archive and restore must preserve movie IDs, metadata and engagement history. This action will be enabled after its archive ledger and restore tests are in place."],
    settings: ["Workspace access", `Signed in as ${studio.email || "OAFLIX user"} · ${roleLabels[studio.role] || studio.role}. Existing Viewer identity and roles remain separate.`]
  };
  const [title, body] = messages[key];
  setPageHtml(key, panelEmpty(title, body));
}

async function showPage(key) {
  if (!pageMeta[key]) key = "overview";
  try {
    if (key === "overview") return await loadOverview();
    if (key === "library") return await loadLibrary();
    if (key === "upload") return await loadUpload();
    if (key === "reviews") return await loadReviews();
    if (key === "publishing") return await loadPublishing();
    if (key === "creators") return await loadCreators();
    if (key === "analytics") return await loadAnalytics();
    return loadUnavailable(key);
  } catch (error) {
    showError(error);
  }
}

nav.addEventListener("click", event => {
  const button = event.target.closest("[data-page]");
  if (button) showPage(button.dataset.page);
});
pageContent.addEventListener("click", event => {
  const go = event.target.closest("[data-go]");
  if (go) return showPage(go.dataset.go);
  const review = event.target.closest("[data-review]");
  if (review) return reviewSubmission(review.dataset.id, review.dataset.review);
  const publish = event.target.closest("[data-publish]");
  if (publish) return togglePublish(publish.dataset.id, publish.dataset.publish === "on");
  const memberRole = event.target.closest("[data-member-role]");
  if (memberRole) return changeMembership(memberRole.dataset.user, memberRole.dataset.memberRole);
  const memberStatus = event.target.closest("[data-member-status]");
  if (memberStatus) return changeMembershipStatus(memberStatus.dataset.user, memberStatus.dataset.memberStatus);
});

window.addEventListener("studio:authorized", event => {
  studio = event.detail;
  nav.querySelectorAll("[data-page]").forEach(button => {
    const adminOnly = ["publishing", "creators", "archive"].includes(button.dataset.page);
    const moderatorOnly = button.dataset.page === "reviews";
    button.hidden = (adminOnly && studio.role !== "super_admin") ||
      (moderatorOnly && studio.role === "creator");
  });
  showPage("overview");
});
initializeStudioAuth();
