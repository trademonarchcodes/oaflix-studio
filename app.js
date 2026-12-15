import { initializeStudioAuth, supabase, SUPABASE_PUBLISHABLE_KEY } from "./auth.js";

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
  genres: ["Genre Management", "CATALOGUE TAXONOMY", "Keep discovery organised.", "Create, rename and remove viewer genres."],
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
  let query = supabase.from("movies").select("id,title,producer,status,is_published,moderation_status,created_at,views_count,likes_count,content_type,submission_id").order("created_at", {ascending:false}).limit(150);
  if (studio.role === "creator") {
    const {data: ownSubmissions,error: ownError}=await supabase.from("movie_submissions").select("id").eq("publisher_id",studio.userId);
    if(ownError)throw ownError;
    const ids=(ownSubmissions||[]).map(x=>x.id);
    if(!ids.length){document.querySelector("#libraryRows").innerHTML=panelEmpty("No published content yet","Your approved titles will appear here.");return;}
    query=query.in("submission_id",ids);
  }
  const {data,error}=await query;
  if(error){showError(error);document.querySelector("#libraryRows").innerHTML=panelEmpty("Catalogue unavailable",error.message);return;}
  let activeArchives=new Set();
  if(studio.role==="super_admin"){
    const {data:archived,error:archiveError}=await supabase.from("studio_archived_movies").select("movie_id").is("restored_at",null);
    if(archiveError)throw archiveError;
    activeArchives=new Set((archived||[]).map(item=>item.movie_id));
  }
  const rows=(data||[]).map(movie=>{
    const canManage=studio.role==="super_admin"||studio.role==="creator";
    const actions=(canManage?'<button class="mini-action" data-edit-movie="'+movie.id+'">Edit</button><button class="mini-action danger" data-delete-movie="'+movie.id+'">Delete permanently</button>':"")+
      (studio.role==="super_admin"?(activeArchives.has(movie.id)?'<span class="status-pill draft">Archived</span>':'<button class="mini-action danger" data-archive-movie="'+movie.id+'">Archive</button>'):"");
    return '<tr><td><strong>'+escapeHtml(movie.title)+'</strong><small>'+escapeHtml(movie.producer||"—")+' · '+escapeHtml((movie.content_type||"movie").replace("_"," "))+'</small></td><td>'+escapeHtml(movie.status||"—")+'</td><td><span class="status-pill '+(movie.is_published?"approved":"draft")+'">'+(movie.is_published?"Published":"Unpublished")+'</span></td><td>'+moneylessNumber(movie.views_count)+'</td><td>'+dateLabel(movie.created_at)+'</td><td>'+actions+'</td></tr>';
  });
  const {data:genreRows}=await supabase.from("content_genres").select("name").eq("is_active",true).order("sort_order").order("name");
  const genreOptions=(genreRows||[]).map(g=>'<option value="'+escapeHtml(g.name)+'">'+escapeHtml(g.name)+'</option>').join("");
  document.querySelector("#libraryRows").innerHTML=table(["TITLE","TYPE","VISIBILITY","VIEWS","ADDED","ACTION"],rows,"No catalogue titles are available to your account yet.")+
    '<dialog class="edit-content-dialog" id="editContentDialog"><form id="editContentForm" class="studio-form" method="dialog"><h2>Edit published content</h2><input type="hidden" name="id"><div class="form-grid"><label>Title<input name="title" required maxlength="160"></label><label>Producer<input name="producer" maxlength="120"></label><label class="wide">Synopsis<textarea name="synopsis" rows="4" maxlength="5000"></textarea></label><label>Genres<select name="genres" multiple size="5">'+genreOptions+'</select></label><label>Replace cover artwork<input name="poster" type="file" accept="image/jpeg,image/png,image/webp"></label><label class="wide">Replace video file<input name="video" type="file" accept="video/mp4,video/webm,video/quicktime"><small class="form-hint">Leave empty to keep the current video. A replacement video updates the original playback source.</small></label></div><div class="form-actions"><button class="button button-secondary" type="button" data-close-edit>Cancel</button><button class="button button-primary" type="submit">Save changes</button></div><p class="auth-message" id="editContentMessage" role="status"></p></form></dialog>';
  document.querySelector("#editContentForm").addEventListener("submit",saveMovieEdit);
}

async function editMovieContent(id) {
  const {data:movie,error}=await supabase.from("movies").select("*").eq("id",id).single();
  if(error){showError(error);return;}
  const form=document.querySelector("#editContentForm");
  if(!form)return;
  form.elements.id.value=movie.id;
  form.elements.title.value=movie.title||"";
  form.elements.producer.value=movie.producer||"";
  form.elements.synopsis.value=movie.synopsis||"";
  const selected=new Set(movie.genres||[]);
  Array.from(form.elements.genres.options).forEach(option=>{option.selected=selected.has(option.value);});
  form.elements.poster.value="";
  form.elements.video.value="";
  document.querySelector("#editContentMessage").textContent="";
  document.querySelector("#editContentDialog").showModal();
}

async function saveMovieEdit(event) {
  event.preventDefault();
  const form=event.currentTarget;
  const message=document.querySelector("#editContentMessage");
  const button=form.querySelector('button[type="submit"]');
  const values=Object.fromEntries(new FormData(form).entries());
  const posterFile=form.elements.poster.files[0];
  const videoFile=form.elements.video.files[0];
  if(posterFile&&posterFile.size>10*1024*1024){message.textContent="Cover artwork must be 10 MB or smaller.";return;}
  if(videoFile&&videoFile.size>50*1024*1024){message.textContent="Video files must be 50 MB or smaller on the current plan.";return;}
  if(videoFile&&!["video/mp4","video/webm","video/quicktime"].includes(videoFile.type)){message.textContent="Video must be MP4, WebM or MOV.";return;}
  const {data:movie,error}=await supabase.from("movies").select("*").eq("id",values.id).single();
  if(error){showError(error);return;}
  button.disabled=true;
  const uploaded=[];
  const removed=[];
  try{
    const base=studio.userId+"/studio/"+(movie.submission_id||movie.id)+"/edits/"+Date.now();
    const patch={
      title:values.title.trim(),producer:(values.producer||"").trim(),
      synopsis:values.synopsis||"",
      genres:Array.from(form.elements.genres.selectedOptions).map(option=>option.value),
      updated_at:new Date().toISOString()
    };
    if(posterFile){
      const path=await uploadStudioFile(posterFile,base+"/poster."+safeFileExtension(posterFile,"jpg"));
      uploaded.push(path);patch.poster_path=path;removed.push(movie.poster_path);
    }
    if(videoFile){
      const path=await uploadStudioFile(videoFile,base+"/video."+safeFileExtension(videoFile,"mp4"));
      uploaded.push(path);patch.video_path=path;removed.push(movie.video_path);
      const sources=Array.isArray(movie.playback_sources)?movie.playback_sources:[];
      patch.playback_sources=[{label:"Original",path,default:true},...sources.filter(source=>Number(source.height)>0)];
      sources.filter(source=>!Number(source.height)&&source.path).forEach(source=>removed.push(source.path));
    }
    const {error:updateError}=await supabase.from("movies").update(patch).eq("id",movie.id);
    if(updateError)throw updateError;
    const cleanup=removed.filter(Boolean);
    if(cleanup.length){
      const {error:cleanupError}=await supabase.storage.from("oaflix-media").remove(cleanup);
      if(cleanupError)message.textContent="Saved. Some replaced files could not be removed: "+cleanupError.message;
    }
    document.querySelector("#editContentDialog").close();
    await loadLibrary();
  }catch(error){
    if(uploaded.length)await supabase.storage.from("oaflix-media").remove(uploaded);
    message.textContent=error.message||"Could not save content changes.";
  }finally{button.disabled=false;}
}

async function permanentlyDeleteMovie(id) {
  if(!confirm("Permanently delete this title and all of its episodes or parts? This cannot be undone."))return;
  const {data:paths,error}=await supabase.rpc("studio_delete_movie_content",{p_movie_id:id});
  if(error){showError(error);return;}
  if(Array.isArray(paths)&&paths.length){
    const {error:storageError}=await supabase.storage.from("oaflix-media").remove(paths);
    if(storageError)showError(new Error("Catalogue deleted, but some media files could not be removed: "+storageError.message));
  }
  await loadLibrary();
}

async function uploadStudioFile(file, objectPath, onProgress) {
  const { data: { session }, error: sessionError } = await supabase.auth.getSession();
  if (sessionError || !session?.access_token) throw new Error("Your session expired. Sign in again before uploading.");
  const { Upload } = await import("https://esm.sh/tus-js-client@4.3.1");
  const projectId = "ucmjkynbsuwvaqtfzrcq";
  return new Promise((resolve, reject) => {
    const upload = new Upload(file, {
      endpoint: `https://${projectId}.storage.supabase.co/storage/v1/upload/resumable`,
      retryDelays: [0, 3000, 5000, 10000, 20000],
      headers: { authorization: `Bearer ${session.access_token}`, apikey: SUPABASE_PUBLISHABLE_KEY, "x-upsert": "false" },
      uploadDataDuringCreation: true,
      fingerprint: (file, options) => Promise.resolve(`${options.endpoint}:${options.metadata.objectName}:${file.name}:${file.size}:${file.lastModified}`),
      removeFingerprintOnSuccess: true,
      metadata: {
        bucketName: "oaflix-media", objectName: objectPath,
        contentType: file.type, cacheControl: "3600"
      },
      chunkSize: 6 * 1024 * 1024,
      onError: reject,
      onProgress: (uploaded, total) => onProgress?.(Math.round(uploaded / total * 100)),
      onSuccess: () => resolve(objectPath)
    });
    upload.findPreviousUploads().then(previous => {
      if (previous.length) upload.resumeFromPreviousUpload(previous[0]);
      upload.start();
    }).catch(reject);
  });
}

function safeFileExtension(file, fallback) {
  const ext = file.name.split(".").pop()?.toLowerCase().replace(/[^a-z0-9]/g, "");
  return ext && ext.length <= 8 ? ext : fallback;
}

async function loadUpload() {
  let ownParentSubmissionIds = null;
  if (studio.role === "creator") {
    const {data: ownRows,error: ownError}=await supabase.from("movie_submissions").select("id").eq("publisher_id",studio.userId);
    if(ownError)throw ownError;
    ownParentSubmissionIds=(ownRows||[]).map(x=>x.id);
  }
  let seriesQuery=supabase.from("movies").select("id,title,submission_id").eq("is_published",true).eq("content_type","series").order("title");
  let movieQuery=supabase.from("movies").select("id,title,submission_id").eq("is_published",true).eq("content_type","movie").order("title");
  if(ownParentSubmissionIds!==null){
    if(ownParentSubmissionIds.length){
      seriesQuery=seriesQuery.in("submission_id",ownParentSubmissionIds);
      movieQuery=movieQuery.in("submission_id",ownParentSubmissionIds);
    }else{
      seriesQuery=seriesQuery.eq("id","00000000-0000-0000-0000-000000000000");
      movieQuery=movieQuery.eq("id","00000000-0000-0000-0000-000000000000");
    }
  }
  const [{ data: seriesParents }, { data: movieParents }, { data: genreRows }] = await Promise.all([
    seriesQuery,
    movieQuery,
    supabase.from("content_genres").select("name").eq("is_active", true).order("sort_order").order("name")
  ]);
  const seriesOptions = (seriesParents || []).map(x => `<option value="${x.id}">${escapeHtml(x.title)}</option>`).join("");
  const movieOptions = (movieParents || []).map(x => `<option value="${x.id}">${escapeHtml(x.title)}</option>`).join("");
  const genreOptions = (genreRows || []).map(x => `<option value="${escapeHtml(x.name)}">${escapeHtml(x.name)}</option>`).join("");
  setPageHtml("upload", notice("Private media uploads", "Uploads use the existing private OAFLIX Storage bucket. The free plan supports files up to 50 MB each; keep an eye on your shared storage and bandwidth allowance.") + `
    <form class="panel studio-form" id="submissionForm">
      <div class="form-grid">
        <label>Content type<select name="content_type" id="contentType" required>
          <option value="movie">Single movie</option><option value="series">Series (create a series page)</option>
          <option value="episode">Series episode</option><option value="movie_part">Single movie with parts</option>
          <option value="documentary">Documentary</option><option value="short_film">Short film</option>
        </select></label>
        <label>Title<input name="title" required maxlength="160" placeholder="Film or programme title"></label>
        <div class="wide" id="episodeFields" hidden>
          <div class="form-grid">
            <label>Parent series<select name="episode_parent" id="episodeParent"><option value="">Choose a published series</option>${seriesOptions}</select></label>
            <label>Season number<input name="season_number" type="number" min="1" step="1" value="1"></label>
            <label>Episode number<input name="episode_number" type="number" min="1" step="1" value="1"></label>
            <label>Episode title<input name="episode_title" maxlength="160" placeholder="Optional episode name"></label>
          </div>
        </div>
        <div class="wide" id="partFields" hidden>
          <div class="form-grid">
            <label>Parent single movie<select name="part_parent" id="partParent"><option value="">Choose a published movie</option>${movieOptions}</select></label>
            <label>Part number<input name="part_number" type="number" min="1" step="1" value="1"></label>
          </div>
        </div>
        <p class="form-hint wide" id="contentTypeHint">Choose the content type so OAFLIX can show the correct playback navigation.</p>
        <label>Producer<input name="producer" required maxlength="120" placeholder="Producer or studio"></label>
        <label>Director<input name="director" maxlength="120" placeholder="Director (optional)"></label>
        <label>Runtime (minutes)<input name="runtime_minutes" type="number" min="1" max="1000" placeholder="e.g. 95"></label>
        <label class="wide">Synopsis<textarea name="synopsis" rows="4" maxlength="5000" placeholder="Tell viewers what this story is about…"></textarea></label>
        <label>Genres<select name="genres" id="submissionGenres" multiple size="4">${genreOptions}</select><small class="form-hint">Select one or more active genres.</small></label>
        <label>Content rating<input name="content_rating" maxlength="20" placeholder="e.g. 13+"></label>
        <label>Cover artwork<input name="poster" type="file" accept="image/jpeg,image/png,image/webp" required></label>
        <label>Video file (original)<input name="video" type="file" accept="video/mp4,video/webm,video/quicktime"></label>
        <label>1080p version (optional)<input name="video_1080p" type="file" accept="video/mp4,video/webm"></label>
        <label>720p version (optional)<input name="video_720p" type="file" accept="video/mp4,video/webm"></label>
        <label>480p version (optional)<input name="video_480p" type="file" accept="video/mp4,video/webm"></label>
        <label>360p version (optional)<input name="video_360p" type="file" accept="video/mp4,video/webm"></label>
        <label>English subtitles (.vtt)<input name="subtitle_en" type="file" accept=".vtt,text/vtt"></label>
        <label>French subtitles (.vtt)<input name="subtitle_fr" type="file" accept=".vtt,text/vtt"></label>
        <label>Yoruba subtitles (.vtt)<input name="subtitle_yo" type="file" accept=".vtt,text/vtt"></label>
        <label>Spanish subtitles (.vtt)<input name="subtitle_es" type="file" accept=".vtt,text/vtt"></label>
        <label>Alternate English audio (video file)<input name="audio_en" type="file" accept="video/mp4,video/webm"></label>
        <label>Alternate French audio (video file)<input name="audio_fr" type="file" accept="video/mp4,video/webm"></label>
        <label>Alternate Yoruba audio (video file)<input name="audio_yo" type="file" accept="video/mp4,video/webm"></label>
        <label>Intro start (seconds)<input name="intro_start_seconds" type="number" min="0" placeholder="Optional"></label>
        <label>Intro end (seconds)<input name="intro_end_seconds" type="number" min="1" placeholder="Optional"></label>
      </div>
      <div class="form-actions"><button class="button button-secondary" type="button" data-save-draft>Save metadata draft</button><button class="button button-primary" type="submit">Upload & submit for review</button></div>
      <p class="form-hint">Maximum 10 MB for artwork and 50 MB per video file on the Free plan. Add optional resolution versions, WebVTT subtitles and alternate audio. Quality options only appear when that version is uploaded. Full-length high-bitrate films need a higher storage plan or external video processing.</p>
      <p class="auth-message" id="submissionMessage" role="status"></p>
    </form>`);
  const form = document.querySelector("#submissionForm");
  async function saveSubmission(status) {
    const message = document.querySelector("#submissionMessage");
    const submitButton = form.querySelector('button[type="submit"]');
    const draftButton = form.querySelector("[data-save-draft]");
    const values = Object.fromEntries(new FormData(form).entries());
    const posterFile = form.elements.poster.files[0];
    const videoFile = form.elements.video.files[0];
    const contentType = values.content_type || "movie";
    const parentContentId = contentType === "episode" ? values.episode_parent : contentType === "movie_part" ? values.part_parent : null;
    const renditions = [1080,720,480,360].map(height => ({height,file:form.elements[`video_${height}p`].files[0]})).filter(x=>x.file);
    const subtitleFiles = [{language:"en",label:"English"},{language:"fr",label:"French"},{language:"yo",label:"Yoruba"},{language:"es",label:"Spanish"}].map(x=>({...x,file:form.elements[`subtitle_${x.language}`].files[0]})).filter(x=>x.file);
    const audioFiles = [{language:"en",label:"English"},{language:"fr",label:"French"},{language:"yo",label:"Yoruba"}].map(x=>({...x,file:form.elements[`audio_${x.language}`].files[0]})).filter(x=>x.file);
    const title = values.title.trim();
    const producer = values.producer.trim();
    if (!title || !producer) { document.querySelector("#submissionMessage").textContent = "Title and producer are required."; return; }
    if (status === "pending") {
      if (!posterFile || (contentType !== "series" && !videoFile)) { message.textContent = contentType === "series" ? "Choose a cover image for the series." : "Choose both a cover image and a video file."; return; }
      if (contentType === "episode" && (!parentContentId || !values.season_number || !values.episode_number)) { message.textContent = "Choose a parent series and enter the season and episode numbers."; return; }
      if (contentType === "movie_part" && (!parentContentId || !values.part_number)) { message.textContent = "Choose the parent movie and enter the part number."; return; }
      if (posterFile.size > 10 * 1024 * 1024) { message.textContent = "Cover artwork must be 10 MB or smaller."; return; }
      if ([videoFile,...renditions.map(x=>x.file),...audioFiles.map(x=>x.file)].filter(Boolean).some(file=>file.size>50*1024*1024)) { message.textContent = "Each video version or alternate audio file must be 50 MB or smaller on the current Free plan."; return; }
      if (subtitleFiles.some(x=>x.file.size>2*1024*1024||!x.file.name.toLowerCase().endsWith(".vtt"))) { message.textContent = "Subtitle files must be WebVTT .vtt files no larger than 2 MB."; return; }
      if (!["image/jpeg","image/png","image/webp"].includes(posterFile.type)) { message.textContent = "Cover must be JPG, PNG or WebP."; return; }
      if (videoFile && !["video/mp4","video/webm","video/quicktime"].includes(videoFile.type)) { message.textContent = "Video must be MP4, WebM or MOV."; return; }
    }
    const payload = {
      publisher_id: studio.userId, title, producer, synopsis: values.synopsis || "",
      content_type: contentType, parent_content_id: parentContentId || null,
      season_number: contentType === "episode" ? Number(values.season_number) : null,
      episode_number: contentType === "episode" ? Number(values.episode_number) : null,
      part_number: contentType === "movie_part" ? Number(values.part_number) : null,
      episode_title: contentType === "episode" ? (values.episode_title || null) : null,
      director: values.director || null,
      runtime_minutes: values.runtime_minutes ? Number(values.runtime_minutes) : null,
      genres: Array.from(form.elements.genres.selectedOptions).map(option => option.value),
      content_rating: values.content_rating || null,
      status: status === "pending" ? "draft" : status,
      playback_sources: [], subtitle_tracks: [], audio_tracks: [],
      intro_start_seconds: values.intro_start_seconds ? Number(values.intro_start_seconds) : null,
      intro_end_seconds: values.intro_end_seconds ? Number(values.intro_end_seconds) : null
    };
    submitButton.disabled = true;
    draftButton.disabled = true;
    try {
      const { data: submission, error } = await supabase.from("movie_submissions").insert(payload).select("id").single();
      if (error) throw error;
      if (status === "draft") {
        message.textContent = "Metadata draft saved successfully.";
        form.reset();
        return;
      }
      const base = `${studio.userId}/studio/${submission.id}`;
      const uploadedPaths = [];
      try {
        message.textContent = "Uploading cover artwork… 0%";
        const posterPath = await uploadStudioFile(posterFile, `${base}/poster.${safeFileExtension(posterFile,"jpg")}`, percent => { message.textContent = `Uploading cover artwork… ${percent}%`; });
        uploadedPaths.push(posterPath);
        message.textContent = "Uploading original video… 0%";
        let videoPath = null;
        const playbackSources = [];
        if (videoFile) {
          videoPath = await uploadStudioFile(videoFile, `${base}/video.${safeFileExtension(videoFile,"mp4")}`, percent => { message.textContent = `Uploading original video… ${percent}%`; });
          uploadedPaths.push(videoPath);
          playbackSources.push({label:"Original",path:videoPath,default:true});
        }
        for (const rendition of renditions) {
          const path = await uploadStudioFile(rendition.file, `${base}/video-${rendition.height}p.${safeFileExtension(rendition.file,"mp4")}`, percent => { message.textContent = `Uploading ${rendition.height}p… ${percent}%`; });
          uploadedPaths.push(path);
          playbackSources.push({label:`${rendition.height}p`,height:rendition.height,path,default:false});
        }
        const subtitleTracks = [];
        for (const track of subtitleFiles) {
          const vttFile = new File([track.file], track.file.name, { type: "text/vtt" });
          const path = await uploadStudioFile(vttFile, `${base}/subtitles-${track.language}.vtt`, percent => { message.textContent = `Uploading ${track.label} subtitles… ${percent}%`; });
          uploadedPaths.push(path);
          subtitleTracks.push({label:track.label,language:track.language,path,kind:"subtitles"});
        }
        const audioTracks = [];
        for (const track of audioFiles) {
          const path = await uploadStudioFile(track.file, `${base}/audio-${track.language}.${safeFileExtension(track.file,"mp4")}`, percent => { message.textContent = `Uploading ${track.label} audio… ${percent}%`; });
          uploadedPaths.push(path);
          audioTracks.push({label:track.label,language:track.language,path});
        }
        const { error: updateError } = await supabase.from("movie_submissions")
          .update({ poster_path: posterPath, video_path: videoPath, playback_sources: playbackSources, subtitle_tracks: subtitleTracks, audio_tracks: audioTracks, status: "pending" })
          .eq("id", submission.id);
        if (updateError) throw updateError;
      } catch (uploadError) {
        if (uploadedPaths.length) await supabase.storage.from("oaflix-media").remove(uploadedPaths);
        throw uploadError;
      }
      message.textContent = contentType === "series" ? "Series page submitted for review. You can add episodes after it is approved." : "Upload complete. Your content has been submitted for review.";
      form.reset();
    } catch (error) {
      message.textContent = error.message || "Submission failed. Your metadata draft may still be saved.";
    } finally {
      submitButton.disabled = false;
      draftButton.disabled = false;
    }
  }
  const typeSelect = form.elements.content_type;
  const videoInput = form.elements.video;
  const episodeFields = document.querySelector("#episodeFields");
  const partFields = document.querySelector("#partFields");
  const typeHint = document.querySelector("#contentTypeHint");
  function syncContentType() {
    const type = typeSelect.value;
    episodeFields.hidden = type !== "episode";
    partFields.hidden = type !== "movie_part";
    videoInput.required = type !== "series";
    typeHint.textContent = type === "series"
      ? "A series is a parent page. Submit it with artwork first, then add its episodes after approval."
      : type === "episode"
        ? "Episodes are grouped under the selected series. Viewers will see Previous / Next Episode navigation."
        : type === "movie_part"
          ? "Parts are grouped under the selected single movie. Viewers will see Previous / Next Part navigation."
          : "This is a standalone title. No episode or part navigation will be shown.";
  }
  typeSelect.addEventListener("change", syncContentType);
  syncContentType();
  form.querySelector("[data-save-draft]").addEventListener("click", () => saveSubmission("draft"));
  form.addEventListener("submit", event => { event.preventDefault(); saveSubmission("pending"); });
}

async function loadReviews() {
  setPageHtml("reviews", '<div class="section-heading"><div><h2>Review queue</h2><p>Pending submissions and their current status.</p></div><span class="muted-label">SECURE REVIEW</span></div><div id="reviewRows">Loading submissions…</div>');
  let query = supabase.from("movie_submissions").select("id,title,producer,synopsis,genres,status,created_at,publisher_id,poster_path,video_path,content_type").order("created_at", { ascending: false }).limit(100);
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
    const mediaReady = Boolean(item.poster_path && (item.content_type === "series" || item.video_path));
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

async function loadGenres() {
  if (studio.role !== "super_admin") {
    setPageHtml("genres", panelEmpty("Super Admin access required", "Only a Studio Super Admin can manage genres."));
    return;
  }
  setPageHtml("genres", '<div class="section-heading"><div><h2>Viewer genres</h2><p>Shared genre options for all publishers and the OAFLIX catalogue.</p></div></div><form class="panel studio-form compact-form" id="genreForm"><div class="form-grid"><label>New genre<input name="name" required maxlength="50" placeholder="e.g. African Cinema"></label><label>Sort order<input name="sort_order" type="number" min="0" value="0"></label></div><div class="form-actions"><button class="button button-primary" type="submit">Create genre</button></div></form><div id="genreRows">Loading genres…</div>');
  async function refresh() {
    const {data,error}=await supabase.from("content_genres").select("id,name,is_active,sort_order").order("sort_order").order("name");
    if(error)throw error;
    const rows=(data||[]).map(g=>'<tr><td><strong>'+escapeHtml(g.name)+'</strong></td><td>'+(g.is_active?'Active':'Hidden')+'</td><td><button class="mini-action" data-edit-genre="'+g.id+'">Rename</button><button class="mini-action" data-toggle-genre="'+g.id+'" data-active="'+g.is_active+'">'+(g.is_active?'Hide':'Activate')+'</button><button class="mini-action danger" data-delete-genre="'+g.id+'">Delete</button></td></tr>');
    document.querySelector("#genreRows").innerHTML=table(["GENRE","STATUS","ACTION"],rows,"No genres yet.");
  }
  await refresh();
  document.querySelector("#genreForm").addEventListener("submit",async event=>{
    event.preventDefault();
    const values=Object.fromEntries(new FormData(event.currentTarget).entries());
    const {error}=await supabase.from("content_genres").insert({name:values.name.trim(),sort_order:Number(values.sort_order)||0});
    if(error){showError(error);return;}
    event.currentTarget.reset();await refresh();
  });
  document.querySelector("#genreRows").addEventListener("click",async event=>{
    const edit=event.target.closest("[data-edit-genre]");
    const toggle=event.target.closest("[data-toggle-genre]");
    const del=event.target.closest("[data-delete-genre]");
    if(edit){
      const {data,error}=await supabase.from("content_genres").select("name").eq("id",edit.dataset.editGenre).single();
      if(error){showError(error);return;}
      const name=prompt("Rename genre:",data.name);if(name===null)return;
      const {error:updateError}=await supabase.from("content_genres").update({name:name.trim(),updated_at:new Date().toISOString()}).eq("id",edit.dataset.editGenre);
      if(updateError)showError(updateError);else await refresh();
    }
    if(toggle){
      const {error}=await supabase.from("content_genres").update({is_active:toggle.dataset.active!=="true",updated_at:new Date().toISOString()}).eq("id",toggle.dataset.toggleGenre);
      if(error)showError(error);else await refresh();
    }
    if(del&&confirm("Delete this genre permanently? Existing titles keep their saved labels.")){
      const {error}=await supabase.from("content_genres").delete().eq("id",del.dataset.deleteGenre);
      if(error)showError(error);else await refresh();
    }
  });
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

async function loadMediaLibrary() {
  if (studio.role === "moderator") {
    setPageHtml("media", panelEmpty("Media access is restricted", "Only creators can browse their own uploads. Studio Super Admins can browse all Studio media."));
    return;
  }
  setPageHtml("media", notice("Private OAFLIX media", "These files remain in the existing private oaflix-media bucket. Only their owner and Studio Super Admins can browse them here.") + `
    <section class="panel" style="padding:22px;margin-bottom:18px">
      <div class="panel-heading"><div><h2>Vidara video hosting</h2><p>Secure provider connection. Your API key stays on the server.</p></div><span class="status-pill draft" id="vidaraStatus">Not checked</span></div>
      <p id="vidaraDetails" class="muted-label">Connect to verify your Vidara account and upload server.</p>
      <button class="button button-primary" type="button" id="connectVidara">Verify Vidara connection</button>
    </section>
    <div id="mediaRows">Loading private media…</div>`);
  const bucket = supabase.storage.from("oaflix-media");
  let owners = [];
  if (studio.role === "super_admin") {
    const { data, error } = await bucket.list("", { limit: 100 });
    if (error) throw error;
    owners = (data || []).filter(item => !item.id).map(item => item.name);
  } else {
    owners = [studio.userId];
  }
  const files = [];
  for (const ownerId of owners) {
    const { data: submissions, error } = await bucket.list(`${ownerId}/studio`, { limit: 100 });
    if (error) {
      if (studio.role === "super_admin") continue;
      throw error;
    }
    for (const folder of (submissions || []).filter(item => !item.id)) {
      const { data: assets, error: assetError } = await bucket.list(`${ownerId}/studio/${folder.name}`, {
        limit: 100, sortBy: { column: "created_at", order: "desc" }
      });
      if (assetError) {
        if (studio.role === "super_admin") continue;
        throw assetError;
      }
      for (const item of assets || []) {
        if (item.id) files.push({ ...item, ownerId, submissionFolder: folder.name });
      }
    }
  }
  const rows = files.map(file => {
    const size = Number(file.metadata?.size || 0);
    const label = size >= 1024 * 1024 ? `${(size / 1024 / 1024).toFixed(1)} MB` : `${Math.max(1,Math.round(size / 1024))} KB`;
    return `<tr><td><strong>${escapeHtml(file.name)}</strong><small>${studio.role === "super_admin" ? escapeHtml(file.ownerId.slice(0,8)) : "Your upload"}</small></td><td>${escapeHtml(file.metadata?.mimetype || "Media")}</td><td>${label}</td><td>${dateLabel(file.created_at)}</td><td><span class="status-pill approved">Private</span></td></tr>`;
  });
  document.querySelector("#mediaRows").innerHTML = table(["FILE","TYPE","SIZE","UPLOADED","ACCESS"], rows, "No Studio uploads found yet. Files already in the legacy Viewer folders are intentionally left untouched.");
}

async function verifyVidaraConnection(button) {
  const status = document.querySelector("#vidaraStatus");
  const details = document.querySelector("#vidaraDetails");
  button.disabled = true;
  button.textContent = "Checking secure connection…";
  status.textContent = "Checking";
  try {
    const { data, error } = await supabase.functions.invoke("vidara-management", { method: "GET" });
    if (error) throw error;
    if (!data?.connected) throw new Error(data?.error || "Vidara connection could not be verified.");
    status.textContent = "Connected";
    status.className = "status-pill approved";
    const account = data.account || {};
    details.textContent = [
      account.username ? "Account: " + account.username : "Account verified",
      account.storage_left != null ? "Storage left: " + account.storage_left : "",
      account.videos_total != null ? "Videos: " + account.videos_total : "",
      data.upload_server ? "Upload server: " + data.upload_server : ""
    ].filter(Boolean).join(" · ");
    button.textContent = "Connection verified";
  } catch (error) {
    status.textContent = "Not connected";
    status.className = "status-pill rejected";
    details.textContent = error?.message || "Could not verify Vidara. Check the secret and try again.";
    button.textContent = "Retry connection";
    button.disabled = false;
  }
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


async function loadArchive() {
  if (studio.role !== "super_admin") {
    setPageHtml("archive", panelEmpty("Super Admin access required", "Only a Studio Super Admin can archive or restore catalogue titles."));
    return;
  }
  setPageHtml("archive", notice("Reversible archive", "Archiving hides a title from OAFLIX Viewer but keeps its movie ID, metadata, engagement history and media objects intact.") + '<div id="archiveRows">Loading archive…</div>');
  const { data, error } = await supabase.from("studio_archived_movies")
    .select("id,movie_id,archived_at,reason,previous_is_published,previous_status,movie_snapshot")
    .is("restored_at", null).order("archived_at", { ascending: false });
  if (error) { showError(error); document.querySelector("#archiveRows").innerHTML = panelEmpty("Archive unavailable", error.message); return; }
  const rows = (data || []).map(item => {
    const title = item.movie_snapshot?.title || item.movie_id;
    return `<tr><td><strong>${escapeHtml(title)}</strong><small>Movie ID: ${escapeHtml(item.movie_id.slice(0, 8))}…</small></td><td>${dateLabel(item.archived_at)}</td><td>${escapeHtml(item.reason || "—")}</td><td><button class="mini-action" data-restore-movie="${item.id}">Restore</button></td></tr>`;
  });
  document.querySelector("#archiveRows").innerHTML = table(["TITLE","ARCHIVED","REASON","ACTION"], rows, "There are no archived titles. Nothing has been deleted.");
}

async function archiveMovie(movieId) {
  const reason = prompt("Optional archive reason:") || "";
  const { error } = await supabase.rpc("studio_archive_movie", { p_movie_id: movieId, p_reason: reason });
  if (error) { showError(error); return; }
  await loadLibrary();
}
async function restoreMovie(archiveId) {
  if (!confirm("Restore this title to its previous published/unpublished state?")) return;
  const { error } = await supabase.rpc("studio_restore_movie", { p_archive_id: archiveId });
  if (error) { showError(error); return; }
  await loadArchive();
}

async function loadLearn() {
  const canCreate = ["super_admin", "creator"].includes(studio.role);
  const form = canCreate ? `
    <form class="panel studio-form" id="courseForm">
      <div class="section-heading"><div><h2>Create a course</h2><p>Build a structured OAFLIX LEARN experience.</p></div></div>
      <div class="form-grid">
        <label>Course title<input name="title" maxlength="160" required placeholder="e.g. Introduction to Cinematography"></label>
        <label>Course level<select name="level"><option value="beginner">Beginner</option><option value="intermediate">Intermediate</option><option value="advanced">Advanced</option><option value="all-levels">All levels</option></select></label>
        <label class="wide">Description<textarea name="description" rows="3" maxlength="4000" placeholder="What will learners gain from this course?"></textarea></label>
      </div>
      <div class="form-actions"><button class="button button-primary" type="submit">Create course draft</button></div>
      <p class="auth-message" id="courseMessage" role="status"></p>
    </form>` : "";
  setPageHtml("learn", notice("OAFLIX LEARN authoring", "Create courses, organise modules and lessons, and prepare assessments. Course publishing is reserved for Super Admins.") + form + '<div class="section-heading"><div><h2>Courses</h2><p>Course drafts, submissions and published learning experiences.</p></div></div><div id="courseRows">Loading courses…</div>');
  const { data, error } = await supabase.from("studio_courses")
    .select("id,title,slug,level,status,certificate_enabled,created_by,created_at")
    .order("created_at", { ascending: false }).limit(100);
  if (error) { showError(error); document.querySelector("#courseRows").innerHTML = panelEmpty("Courses unavailable", error.message); return; }
  const rows = (data || []).map(course => {
    const actions = [
      `<button class="mini-action" data-open-course="${course.id}">Open</button>`,
      studio.role === "super_admin" && course.status !== "published"
        ? `<button class="mini-action" data-publish-course="${course.id}">Publish</button>` : "",
      studio.role === "creator" && course.created_by === studio.userId && ["draft","rejected"].includes(course.status)
        ? `<button class="mini-action" data-submit-course="${course.id}">Submit for review</button>` : ""
    ].join("");
    return `<tr><td><strong>${escapeHtml(course.title)}</strong><small>${escapeHtml(course.slug)}</small></td><td>${escapeHtml(course.level)}</td><td><span class="status-pill ${escapeHtml(course.status)}">${escapeHtml(course.status)}</span></td><td>${course.certificate_enabled ? "Enabled" : "Off"}</td><td>${dateLabel(course.created_at)}</td><td>${actions || "—"}</td></tr>`;
  });
  document.querySelector("#courseRows").innerHTML = table(["COURSE","LEVEL","STATUS","CERTIFICATES","CREATED","ACTION"], rows, "No courses yet. Create the first OAFLIX LEARN course.");
  const courseForm = document.querySelector("#courseForm");
  if (courseForm) courseForm.addEventListener("submit", async event => {
    event.preventDefault();
    const values = Object.fromEntries(new FormData(courseForm).entries());
    const title = values.title.trim();
    const slug = title.toLowerCase().normalize("NFKD").replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
    if (!slug) { document.querySelector("#courseMessage").textContent = "Enter a valid course title."; return; }
    const { error } = await supabase.from("studio_courses").insert({
      title, slug, description: values.description || "", level: values.level || "beginner",
      status: "draft", created_by: studio.userId, certificate_enabled: true
    });
    if (error) { document.querySelector("#courseMessage").textContent = error.message; return; }
    await loadLearn();
  });
}

async function openCourse(courseId) {
  const { data: course, error } = await supabase.from("studio_courses")
    .select("id,title,slug,description,level,status,certificate_enabled,created_by")
    .eq("id", courseId).single();
  if (error) { showError(error); return; }
  const canEdit = studio.role === "super_admin" ||
    (studio.role === "creator" && course.created_by === studio.userId && ["draft","rejected"].includes(course.status));
  setPageHtml("learn", `
    <div class="section-heading"><div><button class="text-button" data-go="learn">← All courses</button><h2>${escapeHtml(course.title)}</h2><p>${escapeHtml(course.description || "No description yet.")}</p></div><span class="status-pill ${escapeHtml(course.status)}">${escapeHtml(course.status)}</span></div>
    <div class="notice"><span class="notice-icon">✦</span><div><strong>Course structure</strong><p>Organise lessons into modules. Video lessons remain unavailable until private media storage is enabled. Certificates are registered only by a trusted completion workflow.</p></div><span class="notice-tag">LEARN</span></div>
    ${canEdit ? `<form class="panel studio-form compact-form" id="moduleForm"><h2>Add a module</h2><div class="form-grid"><label class="wide">Module title<input name="title" required maxlength="160" placeholder="Module 1 — Foundations"></label><label class="wide">Summary<textarea name="summary" rows="2" maxlength="1500" placeholder="What does this module cover?"></textarea></label></div><div class="form-actions"><button class="button button-primary" type="submit">Add module</button></div></form>` : ""}
    <div id="moduleRows">Loading modules…</div>
    ${canEdit ? `<form class="panel studio-form compact-form" id="assessmentForm"><h2>Assessment outline</h2><div class="form-grid"><label>Assessment title<input name="title" required maxlength="160" placeholder="Final assessment"></label><label>Passing score (%)<input name="passing_score" type="number" min="1" max="100" value="70" required></label><label class="wide">Instructions<textarea name="instructions" rows="2" maxlength="2000" placeholder="Assessment instructions"></textarea></label><label class="wide">Questions (JSON array)<textarea name="questions" rows="5" placeholder='[{"prompt":"What is a shot list?","options":["A filming plan","A camera lens"]}]'></textarea></label></div><div class="form-actions"><button class="button button-secondary" type="submit">Save assessment outline</button></div><p class="form-hint">Store question prompts and options only. Answer keys, secure grading and automatic certificate issuance require the trusted grading service.</p></form>` : ""}
    <div id="assessmentRows"></div>
  `);
  const { data: modules, error: moduleError } = await supabase.from("studio_course_modules")
    .select("id,title,summary,position").eq("course_id", courseId).order("position");
  if (moduleError) { showError(moduleError); return; }
  const moduleIds = (modules || []).map(item => item.id);
  let lessons = [];
  if (moduleIds.length) {
    const result = await supabase.from("studio_course_lessons")
      .select("id,module_id,title,content_type,body,duration_minutes,position")
      .in("module_id", moduleIds).order("position");
    if (result.error) { showError(result.error); return; }
    lessons = result.data || [];
  }
  const lessonMap = new Map();
  for (const lesson of lessons) {
    if (!lessonMap.has(lesson.module_id)) lessonMap.set(lesson.module_id, []);
    lessonMap.get(lesson.module_id).push(lesson);
  }
  const moduleMarkup = (modules || []).map(module => `
    <article class="panel module-card">
      <div class="panel-heading"><div><h2>${escapeHtml(module.title)}</h2><p>${escapeHtml(module.summary || "No summary added.")}</p></div><span class="muted-label">MODULE ${module.position + 1}</span></div>
      ${(lessonMap.get(module.id) || []).map(lesson => `<div class="lesson-row"><div><strong>${escapeHtml(lesson.title)}</strong><small>${escapeHtml(lesson.content_type)} · ${lesson.duration_minutes ? lesson.duration_minutes + " min" : "Duration not set"}</small></div></div>`).join("") || '<p class="form-hint">No lessons in this module yet.</p>'}
      ${canEdit ? `<form class="lesson-form" data-lesson-form data-module="${module.id}"><div class="form-grid"><label>Lesson title<input name="title" required maxlength="160" placeholder="Lesson title"></label><label>Lesson type<select name="content_type"><option value="text">Text lesson</option><option value="resource">Resource</option><option value="quiz">Quiz placeholder</option><option value="video" disabled>Video (R2 not ready)</option></select></label><label class="wide">Lesson content<textarea name="body" rows="3" maxlength="12000" placeholder="Lesson content or resource notes"></textarea></label><label>Duration (minutes)<input name="duration_minutes" type="number" min="1" max="600"></label></div><button class="mini-action" type="submit">Add lesson</button></form>` : ""}
    </article>`).join("");
  document.querySelector("#moduleRows").innerHTML = moduleMarkup || panelEmpty("No modules yet", canEdit ? "Add the first module to structure this course." : "The course author has not added modules yet.");
  const { data: assessments, error: assessmentError } = await supabase.from("studio_course_assessments")
    .select("id,title,instructions,passing_score,created_at").eq("course_id", courseId);
  if (assessmentError) showError(assessmentError);
  document.querySelector("#assessmentRows").innerHTML = assessments?.length
    ? assessments.map(item => `<div class="panel assessment-card"><strong>${escapeHtml(item.title)}</strong><p>${escapeHtml(item.instructions || "No instructions.")}</p><small>Passing score: ${item.passing_score}%</small></div>`).join("")
    : '<p class="form-hint">No assessment outline has been added.</p>';

  const moduleForm = document.querySelector("#moduleForm");
  if (moduleForm) moduleForm.addEventListener("submit", async event => {
    event.preventDefault();
    const values = Object.fromEntries(new FormData(moduleForm).entries());
    const { data: existing } = await supabase.from("studio_course_modules").select("position").eq("course_id", courseId).order("position", { ascending: false }).limit(1);
    const { error } = await supabase.from("studio_course_modules").insert({
      course_id: courseId, title: values.title.trim(), summary: values.summary || "",
      position: existing?.[0]?.position != null ? existing[0].position + 1 : 0
    });
    if (error) { showError(error); return; }
    await openCourse(courseId);
  });
  document.querySelectorAll("[data-lesson-form]").forEach(lessonForm => lessonForm.addEventListener("submit", async event => {
    event.preventDefault();
    const values = Object.fromEntries(new FormData(lessonForm).entries());
    const moduleId = lessonForm.dataset.module;
    const { data: existing } = await supabase.from("studio_course_lessons").select("position").eq("module_id", moduleId).order("position", { ascending: false }).limit(1);
    const { error } = await supabase.from("studio_course_lessons").insert({
      module_id: moduleId, title: values.title.trim(), content_type: values.content_type,
      body: values.body || "", duration_minutes: values.duration_minutes ? Number(values.duration_minutes) : null,
      position: existing?.[0]?.position != null ? existing[0].position + 1 : 0
    });
    if (error) { showError(error); return; }
    await openCourse(courseId);
  }));
  const assessmentForm = document.querySelector("#assessmentForm");
  if (assessmentForm) assessmentForm.addEventListener("submit", async event => {
    event.preventDefault();
    const values = Object.fromEntries(new FormData(assessmentForm).entries());
    let questions = [];
    try {
      questions = values.questions?.trim() ? JSON.parse(values.questions) : [];
      if (!Array.isArray(questions)) throw new Error("Questions must be a JSON array.");
    } catch (error) {
      showError(new Error("Invalid questions JSON. Enter a valid JSON array of prompts and options."));
      return;
    }
    const { error } = await supabase.from("studio_course_assessments").insert({
      course_id: courseId, title: values.title.trim(), instructions: values.instructions || "",
      passing_score: Number(values.passing_score), questions
    });
    if (error) { showError(error); return; }
    await openCourse(courseId);
  });
}

async function submitCourse(courseId) {
  const { error } = await supabase.from("studio_courses")
    .update({ status: "submitted", updated_at: new Date().toISOString() })
    .eq("id", courseId);
  if (error) { showError(error); return; }
  await loadLearn();
}
async function publishCourse(courseId) {
  const { error } = await supabase.from("studio_courses")
    .update({ status: "published", published_at: new Date().toISOString(), updated_at: new Date().toISOString() })
    .eq("id", courseId);
  if (error) { showError(error); return; }
  await loadLearn();
}

function loadUnavailable(key) {
  const messages = {
    media: ["Private media storage", "Studio uploads use the existing private OAFLIX Supabase Storage bucket."],
    settings: ["Workspace access", `Signed in as ${studio.email || "OAFLIX user"} · ${roleLabels[studio.role] || studio.role}. Studio access is separate from legacy Viewer roles.`]
  };
  const [title, body] = messages[key] || ["Not available", "This workspace section is not available yet."];
  setPageHtml(key, panelEmpty(title, body));
}

async function showPage(key) {
  if (!pageMeta[key]) key = "overview";
  try {
    if (key === "overview") return await loadOverview();
    if (key === "library") return await loadLibrary();
    if (key === "upload") return await loadUpload();
    if (key === "genres") return await loadGenres();
    if (key === "reviews") return await loadReviews();
    if (key === "publishing") return await loadPublishing();
    if (key === "creators") return await loadCreators();
    if (key === "analytics") return await loadAnalytics();
    if (key === "learn") return await loadLearn();
    if (key === "archive") return await loadArchive();
    if (key === "media") return await loadMediaLibrary();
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
  const vidara = event.target.closest("#connectVidara");
  if (vidara) return verifyVidaraConnection(vidara);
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
  const editMovie = event.target.closest("[data-edit-movie]");
  if (editMovie) return editMovieContent(editMovie.dataset.editMovie);
  const deleteMovie = event.target.closest("[data-delete-movie]");
  if (deleteMovie) return permanentlyDeleteMovie(deleteMovie.dataset.deleteMovie);
  const closeEdit = event.target.closest("[data-close-edit]");
  if (closeEdit) { document.querySelector("#editContentDialog")?.close(); return; }
  const archive = event.target.closest("[data-archive-movie]");
  if (archive) return archiveMovie(archive.dataset.archiveMovie);
  const restore = event.target.closest("[data-restore-movie]");
  if (restore) return restoreMovie(restore.dataset.restoreMovie);
  const openCourseButton = event.target.closest("[data-open-course]");
  if (openCourseButton) return openCourse(openCourseButton.dataset.openCourse);
  const submitCourseButton = event.target.closest("[data-submit-course]");
  if (submitCourseButton) return submitCourse(submitCourseButton.dataset.submitCourse);
  const publishCourseButton = event.target.closest("[data-publish-course]");
  if (publishCourseButton) return publishCourse(publishCourseButton.dataset.publishCourse);
});

window.addEventListener("studio:authorized", event => {
  studio = event.detail;
  nav.querySelectorAll("[data-page]").forEach(button => {
    const adminOnly = ["publishing", "creators", "archive", "genres"].includes(button.dataset.page);
    const moderatorOnly = button.dataset.page === "reviews";
    button.hidden = (adminOnly && studio.role !== "super_admin") ||
      (moderatorOnly && studio.role === "creator");
  });
  showPage("overview");
});
initializeStudioAuth();
