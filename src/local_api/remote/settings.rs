//! Read-only, authenticated service information. Never serialize AppSettings itself.
use super::super::{HttpContext, HttpRequest, HttpResponse};

pub(super) fn read(request: &HttpRequest, _context: &HttpContext) -> HttpResponse {
    let Some(device) = super::paired_device(request) else {
        return HttpResponse::code(401, "not-paired");
    };
    let Ok(settings) = crate::app_settings::AppSettings::read() else {
        return HttpResponse::code(503, "settings-unavailable");
    };
    let application = request.remote_application.clone().unwrap_or(device.label);
    let processing =
        crate::dictation::config::build_dictation_profiles(&settings.dictation_processing);
    let (mode, cleanup, transformations) =
        processing.remote_summary(&crate::dictation::context::ContextSnapshot {
            application: Some(application),
            ..Default::default()
        });
    let engine = crate::transcription::engine::TranscriptionEngine::shared();
    let active = engine.as_ref().and_then(|engine| engine.held_selection());
    let backend = engine.as_ref().and_then(|engine| engine.held_backend());
    let selection = active.as_ref().unwrap_or(&settings.transcription);
    let model = crate::transcription::models::definition(selection.model);
    HttpResponse::json(
        200,
        &serde_json::json!({
            "version": crate::VERSION,
            "fork": "simbesh/hex",
            "model": model.name,
            "language": selection.language,
            "modelLoaded": active.is_some(),
            "backend": backend.as_ref().map(|b| b.kind.as_str()),
            "computeDevice": backend.as_ref().map(|b| b.device.as_str()),
            "mode": mode,
            "cleanup": cleanup,
            "transformations": transformations,
            "processingLocation": "server",
            "clipboardSupported": super::clipboard::supported(),
            "clipboardEnabled": super::clipboard::supported() && crate::labs::remote_clipboard(),
        }),
    )
}
