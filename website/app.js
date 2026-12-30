/* Manifest Studio web auth. Only the public publishable key is used here. */
(() => {
  const SUPABASE_URL = "https://ucmjkynbsuwvaqtfzrcq.supabase.co";
  const SUPABASE_KEY = "sb_publishable_M-YFR6WlHVbmPQiq6GY3Yg_-6ec8GOP";
  const supabase = window.supabase?.createClient(SUPABASE_URL, SUPABASE_KEY);
  const byId = (id) => document.getElementById(id);
  const message = (value, kind = "error") => {
    const el = byId("form-message");
    if (el) { el.textContent = value; el.className = "form-message " + kind; }
  };
  const register = byId("register-form");
  if (register && supabase) register.addEventListener("submit", async (event) => {
    event.preventDefault();
    const data = new FormData(register);
    const name = String(data.get("name") || "").trim();
    const email = String(data.get("email") || "").trim().toLowerCase();
    const whatsapp = String(data.get("whatsapp") || "").trim();
    const whatsappDigits = whatsapp.replace(/\\D/g, "");
    const password = String(data.get("password") || "");
    const confirm = String(data.get("confirm") || "");
    if (whatsappDigits.length < 8 || whatsappDigits.length > 15) return message("Enter a valid WhatsApp number with its country code.");
    if (password.length < 8) return message("Use a password with at least 8 characters.");
    if (password !== confirm) return message("Your passwords do not match.");
    const submit = register.querySelector("button[type=submit]");
    submit.disabled = true; submit.textContent = "Creating your account…";
    const { data: result, error } = await supabase.auth.signUp({
      email, password,
      options: {
        data: { full_name: name, account_type: "creator", whatsapp_number: whatsapp, phone_number: whatsapp },
        emailRedirectTo: window.location.origin + "/success.html"
      }
    });
    if (error) {
      message(error.message);
      submit.disabled = false; submit.innerHTML = 'Create Creator account <span>↗</span>';
      return;
    }
    const uid = result.user?.id || "";
    window.location.href = "success.html" + (uid ? "?uid=" + encodeURIComponent(uid) : "");
  });
  const login = byId("login-form");
  if (login && supabase) login.addEventListener("submit", async (event) => {
    event.preventDefault();
    const data = new FormData(login);
    const email = String(data.get("email") || "").trim().toLowerCase();
    const password = String(data.get("password") || "");
    const submit = login.querySelector("button[type=submit]");
    submit.disabled = true; submit.textContent = "Signing in…";
    const { data: auth, error } = await supabase.auth.signInWithPassword({ email, password });
    if (error) {
      message(error.message); submit.disabled = false; submit.innerHTML = 'Sign in to Studio <span>↗</span>'; return;
    }
    const userId = auth.user?.id;
    const { data: memberships, error: membershipError } = await supabase
      .from("studio_memberships").select("role,status").eq("user_id", userId).eq("status", "active").limit(1);
    if (membershipError || !memberships?.length) {
      await supabase.auth.signOut();
      message("Your Creator application is awaiting Admin approval. You can sign in after your access has been granted.");
      submit.disabled = false; submit.innerHTML = 'Sign in to Studio <span>↗</span>'; return;
    }
    window.location.href = "download.html";
  });
  const showAccountId = (id) => {
    if (!id || !byId("account-panel")) return;
    byId("account-panel").hidden = false;
    byId("account-id").textContent = id;
    byId("copy-id").onclick = async () => {
      try { await navigator.clipboard.writeText(id); byId("copy-id").textContent = "Copied ✓"; }
      catch { byId("copy-id").textContent = "Select and copy the ID above"; }
    };
  };
  const id = new URLSearchParams(location.search).get("uid");
  if (id) showAccountId(id);
  else if (byId("account-panel") && supabase) {
    supabase.auth.getUser().then(({data}) => showAccountId(data.user?.id));
  }
  const releaseStatus = byId("release-status");
  const downloadButton = byId("download-button");
  if (releaseStatus && downloadButton) {
    // All APK downloads stay on the official Manifest Studio website.
    downloadButton.href = "/downloads/manifest-studio.apk";
    downloadButton.classList.remove("disabled");
    downloadButton.removeAttribute("aria-disabled");
    downloadButton.textContent = "Download APK ↓";
    releaseStatus.textContent = "Latest official signed Android APK";
  }
})();
