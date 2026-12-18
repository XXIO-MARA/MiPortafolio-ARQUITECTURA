package com.miportafolio.controller;

import com.miportafolio.dao.ArchivoDAO;
import com.miportafolio.model.Archivo;
import com.miportafolio.model.Usuario;
import com.miportafolio.service.StorageService;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.Part;

import java.io.IOException;
import java.nio.file.Paths;

/**
 * SubirArchivoServlet — sube un archivo al portafolio.
 *
 * POST /archivos/subir  (o /clases/crear para compat.)
 *
 * Solo la Alumna Titular (esAdmin) puede subir archivos.
 * El archivo se guarda en <contexto>/uploads/ y se registra en BD.
 */
@WebServlet(name = "SubirArchivoServlet",
            urlPatterns = {"/archivos/subir", "/clases/crear"})
@MultipartConfig(
    fileSizeThreshold = 1024 * 1024 * 1,    // 1 MB en memoria (evita OOM en Render)
    maxFileSize       = 1024L * 1024 * 100, // 100 MB por archivo
    maxRequestSize    = 1024L * 1024 * 110  // 110 MB total
)
public class SubirArchivoServlet extends HttpServlet {

    private final ArchivoDAO archivoDAO = new ArchivoDAO();

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse res)
            throws ServletException, IOException {

        req.setCharacterEncoding("UTF-8");

        HttpSession session = req.getSession(false);
        Usuario usuario = (session != null)
                ? (Usuario) session.getAttribute("usuario")
                : null;

        if (usuario == null || !usuario.esAdmin()) {
            res.sendRedirect(req.getContextPath() + "/login");
            return;
        }

        try {
            // ── Leer parámetros ──────────────────────────────
            String semanaStr      = req.getParameter("semana");
            String titulo         = req.getParameter("titulo");
            String descripcion    = req.getParameter("descripcion");
            String tipo           = req.getParameter("tipo");
            String urlSupabase    = req.getParameter("urlSupabase");
            String nombreOriginal = req.getParameter("nombreOriginal");

            // Extraer número de semana (acepta "1", "Semana 1", etc.)
            int semana = 1;
            if (semanaStr != null) {
                String digits = semanaStr.replaceAll("[^0-9]", "");
                if (!digits.isEmpty()) {
                    semana = Math.max(1, Math.min(16, Integer.parseInt(digits)));
                }
            }
            if (tipo  == null || tipo.isBlank())  tipo  = "MATERIAL";
            if (titulo == null || titulo.isBlank()) titulo = "Sin título";

            String nombreServidor = "";
            if (nombreOriginal == null) nombreOriginal = "";

            // ── Modo A: Subida directa previa a Supabase Storage (sin pasar binario por Render) ──
            String expectedPrefix = com.miportafolio.config.SupabaseConfig.getUrl()
                    + "/storage/v1/object/public/"
                    + com.miportafolio.config.SupabaseConfig.getBucket() + "/";

            if (urlSupabase != null && urlSupabase.startsWith(expectedPrefix) && !nombreOriginal.isBlank()) {
                nombreServidor = urlSupabase.trim();
            } else {
                // ── Modo B: Subida tradicional multipart (streaming desde disco) ──
                String contentType = req.getContentType();
                boolean isMultipart = contentType != null && contentType.toLowerCase().startsWith("multipart/");
                if (isMultipart) {
                    Part filePart = req.getPart("archivo");
                    if (filePart != null && filePart.getSize() > 0) {
                        nombreOriginal = Paths.get(
                                filePart.getSubmittedFileName()).getFileName().toString();

                        String uploadDir = getServletContext().getRealPath("/uploads");
                        StorageService storage = new StorageService(uploadDir);
                        try (var in = filePart.getInputStream()) {
                            nombreServidor = storage.guardar(in, nombreOriginal);
                        }
                    }
                }
            }

            if (nombreServidor == null || nombreServidor.isBlank()) {
                res.sendRedirect(req.getContextPath()
                        + "/portafolio?tab=archivos&semana=" + semana + "&msg=upload_err");
                return;
            }

            // ── Registrar en BD ──────────────────────────────
            Archivo archivo = new Archivo(
                    titulo.trim(),
                    descripcion != null ? descripcion.trim() : "",
                    nombreOriginal,
                    nombreServidor,
                    tipo,
                    semana,
                    usuario.getId()
            );
            boolean ok = archivoDAO.guardar(archivo);

            res.sendRedirect(req.getContextPath()
                    + "/portafolio?tab=archivos&semana=" + semana
                    + "&msg=" + (ok ? "upload_ok" : "upload_err"));
        } catch (IllegalStateException ex) {
            System.err.println("[UPLOAD] Archivo supera límite máximo permitido: " + ex.getMessage());
            res.sendRedirect(req.getContextPath()
                    + "/portafolio?tab=archivos&msg=file_too_large");
        } catch (Exception ex) {
            ex.printStackTrace();
            res.sendRedirect(req.getContextPath()
                    + "/portafolio?tab=archivos&msg=upload_err");
        }
    }
}
