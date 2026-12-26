# Terraform for the stop-loss claims monitor on GCP. Written to be read and
# validated, not applied: see "Infrastructure (Phase 6)" in DECISIONS.md.

terraform {
  required_version = ">= 1.6"

  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 6.0"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.6"
    }
  }

  # Remote state in a GCS bucket, named at init time:
  #   terraform init -backend-config="bucket=<state-bucket>" -backend-config="prefix=stoploss"
  # The bucket must be private, versioned and encrypted: state holds the
  # generated database password.
  backend "gcs" {}
}

provider "google" {
  project = var.project_id
  region  = var.region
}
