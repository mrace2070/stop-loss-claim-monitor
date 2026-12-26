resource "google_artifact_registry_repository" "images" {
  repository_id = "stoploss"
  location      = var.region
  format        = "DOCKER"
  description   = "Backend and frontend images for the stop-loss claims monitor."

  depends_on = [google_project_service.enabled]
}
