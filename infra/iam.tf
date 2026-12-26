# Dedicated identities instead of the default compute service account,
# which has broad project Editor rights.

resource "google_service_account" "backend" {
  account_id   = "stoploss-backend"
  display_name = "Stop-loss monitor backend (Cloud Run)"

  depends_on = [google_project_service.enabled]
}

# The frontend only serves static files and proxies /api: it gets no roles.
resource "google_service_account" "frontend" {
  account_id   = "stoploss-frontend"
  display_name = "Stop-loss monitor frontend (Cloud Run)"

  depends_on = [google_project_service.enabled]
}

# Read access to exactly the two secrets the backend needs, not project-wide.
# No roles/cloudsql.client: that role is for the Cloud SQL connector, and the
# backend reaches the database directly over its private IP.
resource "google_secret_manager_secret_iam_member" "backend_db_password" {
  secret_id = google_secret_manager_secret.db_password.id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.backend.email}"
}

resource "google_secret_manager_secret_iam_member" "backend_jwt" {
  secret_id = google_secret_manager_secret.jwt.id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.backend.email}"
}
