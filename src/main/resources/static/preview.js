import { getPreviewPath, isPreviewableMimeType } from "/static/files-list.js";

const fileName = document.querySelector(".preview-file-name");
const closeButton = document.querySelector(".preview-close");
const previousButton = document.querySelector(".preview-previous");
const nextButton = document.querySelector(".preview-next");
const message = document.querySelector(".preview-message");
const stage = document.querySelector(".preview-stage");
const textPreview = document.querySelector(".preview-text");
const pdfPreview = document.querySelector(".preview-pdf");
const image = document.querySelector(".preview-image");
const video = document.querySelector(".preview-video");
// Preview URLs are /preview/<name>-<fileId>/<parent folder id, or "root">. The parent folder is loaded to get the
// previous/next files
const previewMatch = window.location.pathname.match(/^\/preview\/.+-([1-9]\d*)\/(root|[1-9]\d*)$/);

if (
    !(fileName instanceof HTMLParagraphElement) ||
    !(closeButton instanceof HTMLButtonElement) ||
    !(previousButton instanceof HTMLButtonElement) ||
    !(nextButton instanceof HTMLButtonElement) ||
    !(message instanceof HTMLParagraphElement) ||
    !(stage instanceof HTMLElement) ||
    !(textPreview instanceof HTMLPreElement) ||
    !(pdfPreview instanceof HTMLDivElement) ||
    !(image instanceof HTMLImageElement) ||
    !(video instanceof HTMLVideoElement)
) {
    throw new Error("The file preview could not be initialized");
}

const returnStorageKey = "filePreviewReturn";
const currentFileId = previewMatch?.[1];
const parentFolderId = previewMatch?.[2];
let files = [];
let currentIndex = -1;
let returnPath = null;
let returnScrollTop = 0;
let textRequestController = null;
let pdfRequestController = null;
let pdfLoadingTask = null;
let pdfPageObserver = null;
let pdfLoadId = 0;
const pdfRenderTasks = new Set();

// The folder page stores its path and scroll position in sessionStorage before opening a preview. The entry is
// rewritten with the file shown now, so closing the preview returns to the folder with that file in view
function updateReturnLocation(fileId) {
    if (!returnPath)
        return;

    try {
        sessionStorage.setItem(returnStorageKey, JSON.stringify({
            fileId,
            path: returnPath,
            scrollTop: returnScrollTop
        }));
    }
    catch (error) {
        console.error("Unable to update the file preview return location:", error);
    }
}

// A stored location is used only if it belongs to this file and points into /files, so a stale or edited
// entry cannot send the user anywhere else
function loadReturnLocation() {
    try {
        const storedReturn = sessionStorage.getItem(returnStorageKey);
        if (!storedReturn)
            return;

        const returnDetails = JSON.parse(storedReturn);
        if (
            returnDetails.fileId === currentFileId &&
            typeof returnDetails.path === "string" &&
            /^\/files(?:\/|$)/.test(returnDetails.path)
        ) {
            returnPath = returnDetails.path;
            if (typeof returnDetails.scrollTop === "number" && Number.isFinite(returnDetails.scrollTop) && returnDetails.scrollTop >= 0)
                returnScrollTop = returnDetails.scrollTop;
        }
    }
    catch (error) {
        console.error("Unable to read the file preview return location:", error);
    }
}

// Bumping pdfLoadId makes any work still in flight for the previous PDF (download, pdf.js loading, page
// rendering) see a different id and stop instead of drawing into the new preview
function resetPdfPreview() {
    pdfLoadId += 1;
    pdfRequestController?.abort();
    pdfRequestController = null;
    pdfPageObserver?.disconnect();
    pdfPageObserver = null;

    pdfRenderTasks.forEach((task) => task.cancel());
    pdfRenderTasks.clear();

    if (pdfLoadingTask) {
        const previousTask = pdfLoadingTask;
        pdfLoadingTask = null;
        void previousTask.destroy().catch((error) => {
            console.error("Unable to stop the previous PDF preview:", error);
        });
    }

    pdfPreview.replaceChildren();
    pdfPreview.hidden = true;
    updatePdfNavigationContrast();
}

// On phones the previous/next buttons sit on top of the PDF. A button over a (white) page switches to a dark
// style so it stays visible
function updatePdfNavigationContrast() {
    const isMobilePdf = stage.classList.contains("preview-stage-pdf") &&
        window.matchMedia("(max-width: 600px)").matches;
    const pages = isMobilePdf ? pdfPreview.querySelectorAll(".preview-pdf-page") : [];

    [previousButton, nextButton].forEach((button) => {
        const buttonBounds = button.getBoundingClientRect();
        const centerX = buttonBounds.left + buttonBounds.width / 2;
        const centerY = buttonBounds.top + buttonBounds.height / 2;
        let isOverPdfPage = false;

        for (const page of pages) {
            const pageBounds = page.getBoundingClientRect();
            if (
                centerX >= pageBounds.left &&
                centerX <= pageBounds.right &&
                centerY >= pageBounds.top &&
                centerY <= pageBounds.bottom
            ) {
                isOverPdfPage = true;
                break;
            }
        }

        button.classList.toggle("preview-navigation-dark", isOverPdfPage);
    });
}

function renderCurrentFile(updateHistory = false) {
    const file = files[currentIndex];
    if (!file)
        return;

    const previewUrl = `/api/files/${encodeURIComponent(file.id)}/view`;
    resetPdfPreview();
    textRequestController?.abort();
    textRequestController = null;
    textPreview.hidden = true;
    textPreview.textContent = "";
    image.hidden = true;
    video.hidden = true;
    image.removeAttribute("src");
    video.pause();
    video.removeAttribute("src");
    // Without load() the element keeps the previous video and may go on buffering it
    video.load();

    fileName.textContent = file.name;
    document.title = `${file.name} - Preview`;
    message.hidden = true;
    stage.classList.remove("preview-stage-text");
    stage.classList.toggle("preview-stage-pdf", file.mimeType === "application/pdf");

    if (file.mimeType.startsWith("image/")) {
        image.alt = file.name;
        image.dataset.fileId = file.id;
        image.src = previewUrl;
    }
    else if (file.mimeType.startsWith("video/")) {
        video.dataset.fileId = file.id;
        video.hidden = false;
        video.src = previewUrl;
        video.load();
    }
    else if (file.mimeType.startsWith("text/")) {
        loadTextPreview(file.id, previewUrl);
    }
    else if (file.mimeType === "application/pdf") {
        loadPdfPreview(file.id, previewUrl);
    }

    previousButton.disabled = currentIndex === 0;
    nextButton.disabled = currentIndex === files.length - 1;
    updateReturnLocation(file.id);

    if (updateHistory)
        window.history.pushState({}, "", getPreviewPath(file, parentFolderId));
}

async function loadPdfPreview(fileId, previewUrl) {
    const loadId = pdfLoadId;
    const controller = new AbortController();
    pdfRequestController = controller;
    message.textContent = "Loading PDF preview...";
    message.hidden = false;

    try {
        const response = await fetch(previewUrl, { signal: controller.signal });
        if (response.status === 401) {
            window.location.assign("/");
            return;
        }
        if (!response.ok)
            throw new Error(`PDF preview request failed with status ${response.status}`);

        // Each await below can outlast a switch to another file; these checks drop the result when this PDF is
        // no longer the one being shown
        const data = new Uint8Array(await response.arrayBuffer());
        if (controller.signal.aborted || loadId !== pdfLoadId || files[currentIndex]?.id !== fileId)
            return;

        // pdf.js is large, so it is loaded only when a PDF is opened
        const pdfjs = await import("/static/vendor/pdfjs/pdf.mjs");
        if (controller.signal.aborted || loadId !== pdfLoadId || files[currentIndex]?.id !== fileId)
            return;

        pdfjs.GlobalWorkerOptions.workerSrc = "/static/vendor/pdfjs/pdf.worker.mjs";
        const loadingTask = pdfjs.getDocument({
            data,
            isImageDecoderSupported: false,
            isOffscreenCanvasSupported: false
        });
        pdfLoadingTask = loadingTask;
        const pdfDocument = await loadingTask.promise;
        if (controller.signal.aborted || loadId !== pdfLoadId || files[currentIndex]?.id !== fileId)
            return;

        pdfPreview.hidden = false;
        await createPdfPages(pdfDocument, loadId);
        if (loadId === pdfLoadId && files[currentIndex]?.id === fileId)
            message.hidden = true;
    }
    catch (error) {
        if (controller.signal.aborted || loadId !== pdfLoadId)
            return;

        resetPdfPreview();
        console.error("Unable to load PDF preview:", error);
        message.textContent = "Unable to load this PDF preview\nPlease try again later";
        message.hidden = false;
    }
    finally {
        if (pdfRequestController === controller)
            pdfRequestController = null;
    }
}

// Every page gets an empty placeholder with its aspect ratio up front, so the scroll height is right from the
// start. Canvases are drawn only for pages near the visible area and cleared again once far away, which keeps
// memory bounded for long PDFs
async function createPdfPages(pdfDocument, loadId) {
    const pageStates = new WeakMap();
    const pageElements = [];
    // On larger screens each page is sized to fit entirely in view; on phones pages use the full width and scroll
    const fitPageToViewport = !window.matchMedia("(max-width: 600px)").matches;
    const availablePageWidth = Math.max(1, pdfPreview.clientWidth - 16);
    const availablePageHeight = Math.max(1, pdfPreview.clientHeight - 28);

    for (let pageNumber = 1; pageNumber <= pdfDocument.numPages; pageNumber++) {
        const page = await pdfDocument.getPage(pageNumber);
        if (loadId !== pdfLoadId)
            return;

        const pageViewport = page.getViewport({ scale: 1 });
        const pageElement = document.createElement("section");
        pageElement.className = "preview-pdf-page";
        pageElement.setAttribute("aria-label", `Page ${pageNumber}`);
        pageElement.style.aspectRatio = `${pageViewport.width} / ${pageViewport.height}`;
        if (fitPageToViewport) {
            const pageWidth = Math.min(
                availablePageWidth,
                availablePageHeight * pageViewport.width / pageViewport.height
            );
            pageElement.style.width = `${pageWidth}px`;
        }

        const canvas = document.createElement("canvas");
        canvas.setAttribute("role", "img");
        canvas.setAttribute("aria-label", `PDF page ${pageNumber}`);
        pageElement.append(canvas);
        pdfPreview.append(pageElement);
        pageStates.set(pageElement, { page, pageNumber, rendering: false, rendered: false, failed: false });
        pageElements.push(pageElement);
    }

    pdfPageObserver = new IntersectionObserver((entries) => {
        entries.forEach((entry) => {
            const pageState = pageStates.get(entry.target);
            if (!pageState)
                return;

            if (entry.isIntersecting) {
                void renderPdfPage(entry.target, pageState, loadId);
            }
            else if (pageState.rendered) {
                const canvas = entry.target.querySelector("canvas");
                if (canvas instanceof HTMLCanvasElement) {
                    canvas.width = 0;
                    canvas.height = 0;
                }
                pageState.rendered = false;
            }
        });
    }, { root: pdfPreview, rootMargin: "600px 0px" });

    pageElements.forEach((pageElement) => pdfPageObserver.observe(pageElement));
    updatePdfNavigationContrast();
}

async function renderPdfPage(pageElement, pageState, loadId) {
    if (loadId !== pdfLoadId || pageState.rendered || pageState.rendering || pageState.failed)
        return;

    pageState.rendering = true;
    try {
        const canvas = pageElement.querySelector("canvas");
        if (!(canvas instanceof HTMLCanvasElement))
            throw new Error("The PDF page canvas could not be initialized");

        const pageWidth = pageElement.clientWidth;
        if (pageWidth <= 0)
            return;

        const baseViewport = pageState.page.getViewport({ scale: 1 });
        // Draw at the screen's pixel density so text stays sharp, capped at 2x to limit canvas memory
        const outputScale = Math.min(window.devicePixelRatio || 1, 2);
        const viewport = pageState.page.getViewport({
            scale: pageWidth / baseViewport.width * outputScale
        });
        canvas.width = Math.floor(viewport.width);
        canvas.height = Math.floor(viewport.height);

        const canvasContext = canvas.getContext("2d");
        if (!canvasContext)
            throw new Error("The PDF page canvas could not be initialized");

        const renderTask = pageState.page.render({
            canvasContext,
            viewport
        });
        pdfRenderTasks.add(renderTask);
        pageState.renderTask = renderTask;
        await renderTask.promise;
        if (loadId === pdfLoadId)
            pageState.rendered = true;
    }
    catch (error) {
        if (loadId !== pdfLoadId || error?.name === "RenderingCancelledException")
            return;

        pageState.failed = true;
        console.error(`Unable to render PDF page ${pageState.pageNumber}:`, error);
        pageElement.classList.add("preview-pdf-page-error");
        const errorMessage = error instanceof Error ? error.message : "Unknown rendering error";
        pageElement.textContent = `Unable to render PDF page ${pageState.pageNumber}\n${errorMessage}`;
    }
    finally {
        if (pageState.renderTask)
            pdfRenderTasks.delete(pageState.renderTask);
        pageState.renderTask = null;
        pageState.rendering = false;
    }
}

async function loadTextPreview(fileId, previewUrl) {
    const controller = new AbortController();
    textRequestController = controller;
    message.textContent = "Loading preview...";
    message.hidden = false;

    try {
        const response = await fetch(previewUrl, { signal: controller.signal });
        if (response.status === 401) {
            window.location.assign("/");
            return;
        }
        if (!response.ok)
            throw new Error(`Text preview request failed with status ${response.status}`);

        const contents = await response.text();
        if (controller.signal.aborted || files[currentIndex]?.id !== fileId)
            return;

        textPreview.textContent = contents;
        textPreview.hidden = false;
        stage.classList.add("preview-stage-text");
        message.hidden = true;
    }
    catch (error) {
        if (controller.signal.aborted)
            return;

        console.error("Unable to load text preview:", error);
        if (files[currentIndex]?.id !== fileId)
            return;

        message.textContent = "Unable to load this text preview\nPlease try again later";
        message.hidden = false;
    }
    finally {
        if (textRequestController === controller)
            textRequestController = null;
    }
}

function showMessage(text) {
    resetPdfPreview();
    textRequestController?.abort();
    textRequestController = null;
    message.textContent = text;
    message.hidden = false;
    stage.classList.remove("preview-stage-text");
    stage.classList.remove("preview-stage-pdf");
    textPreview.hidden = true;
    image.hidden = true;
    video.pause();
    video.hidden = true;
    previousButton.disabled = true;
    nextButton.disabled = true;
}

function closePreview() {
    if (returnPath) {
        window.location.assign(returnPath);
        return;
    }

    window.location.assign("/files");
}

// Loads the parent folder to get this file's details and the list previous/next moves through, which holds only
// files that can be previewed
async function loadPreviewFiles() {
    if (!currentFileId || !parentFolderId) {
        showMessage("Unable to open this preview\nPlease try again later");
        return;
    }

    try {
        const endpoint = parentFolderId === "root" ? "/api/files" : `/api/files/${parentFolderId}`;
        const response = await fetch(endpoint);
        if (response.status === 401) {
            window.location.assign("/");
            return;
        }
        if (!response.ok)
            throw new Error(`File request failed with status ${response.status}`);

        const directoryContents = await response.json();
        if (!Array.isArray(directoryContents))
            throw new Error("The file list response was not an array");

        directoryContents.forEach((file) => {
            if (typeof file.name !== "string" || typeof file.id !== "string" || !/^[1-9]\d*$/.test(file.id) || typeof file.isDirectory !== "boolean")
                throw new Error("The file list response contained an invalid item");
        
            if (!file.isDirectory && typeof file.mimeType !== "string")
                throw new Error("The file list response contained an invalid MIME type");
        });

        // A link to a file that cannot be previewed downloads it instead
        const requestedFile = directoryContents.find((file) => file.id === currentFileId);
        if (requestedFile && !requestedFile.isDirectory && !isPreviewableMimeType(requestedFile.mimeType)) {
            window.location.assign(`/api/files/${encodeURIComponent(requestedFile.id)}/download`);
            return;
        }

        files = directoryContents.filter((file) => !file.isDirectory && isPreviewableMimeType(file.mimeType));
        currentIndex = files.findIndex((file) => file.id === currentFileId);
        if (currentIndex === -1) {
            showMessage("This file is no longer available in this folder");
            return;
        }

        renderCurrentFile();
    }
    catch (error) {
        console.error("Unable to load preview files:", error);
        showMessage("Unable to load this preview\nPlease try again later");
    }
}

function showMediaError(fileId, messageText) {
    if (files[currentIndex]?.id !== fileId)
        return;
    showMessage(messageText);
}

image.addEventListener("load", () => {
    if (image.dataset.fileId === files[currentIndex]?.id)
        image.hidden = false;
});

image.addEventListener("error", () => {
    showMediaError(image.dataset.fileId, "Unable to display this image");
});

video.addEventListener("error", () => {
    showMediaError(video.dataset.fileId, "Unable to play this video");
});

pdfPreview.addEventListener("scroll", updatePdfNavigationContrast, { passive: true });
window.addEventListener("resize", updatePdfNavigationContrast);

previousButton.addEventListener("click", () => {
    if (currentIndex > 0) {
        currentIndex -= 1;
        renderCurrentFile(true);
    }
});

nextButton.addEventListener("click", () => {
    if (currentIndex < files.length - 1) {
        currentIndex += 1;
        renderCurrentFile(true);
    }
});

closeButton.addEventListener("click", closePreview);

function handlePreviewKeydown(event) {
    if (event.key === "Escape") {
        event.preventDefault();
        closePreview();
    }
    else if (event.key === "ArrowLeft" && currentIndex > 0) {
        event.preventDefault();
        currentIndex -= 1;
        renderCurrentFile(true);
    }
    else if (event.key === "ArrowRight" && currentIndex < files.length - 1) {
        event.preventDefault();
        currentIndex += 1;
        renderCurrentFile(true);
    }
}

document.addEventListener("keydown", handlePreviewKeydown);

// Previous/next push history entries without leaving this page, so Back/Forward land here and switch files
window.addEventListener("popstate", () => {
    const match = window.location.pathname.match(/^\/preview\/.+-([1-9]\d*)\/(root|[1-9]\d*)$/);
    if (!match || match[2] !== parentFolderId)
        return;

    const index = files.findIndex((file) => file.id === match[1]);
    if (index !== -1) {
        currentIndex = index;
        renderCurrentFile();
    }
});

loadReturnLocation();
loadPreviewFiles();
