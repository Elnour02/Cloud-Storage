import { getBrowserPath } from "/static/files-navigation.js";

function formatFileSize(size) {
    if (size < 1024)
        return `${size} B`;
    if (size < 1024 * 1024)
        return `${(size / 1024).toFixed(1)} KB`;
    if (size < 1024 * 1024 * 1024)
        return `${(size / (1024 * 1024)).toFixed(1)} MB`;
    return `${(size / (1024 * 1024 * 1024)).toFixed(1)} GB`;
}

function createFileRow(file, currentPathSegments, navigateToPath) {
    const row = document.createElement("div");
    row.className = "file-row";
    row.setAttribute("role", "row");
    if (file.isDirectory) {
        row.tabIndex = 0;
        row.setAttribute("aria-label", `Open folder ${file.name}`);
        const folderPath = [...currentPathSegments, { name: file.name, id: file.id }];
        row.addEventListener("click", () => navigateToPath(folderPath));
        row.addEventListener("keydown", (event) => {
            if (event.key === "Enter" || event.key === " ") {
                event.preventDefault();
                navigateToPath(folderPath);
            }
        });
    }

    const nameCell = document.createElement("span");
    nameCell.className = "file-name";
    nameCell.setAttribute("role", "cell");

    const icon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    icon.setAttribute("viewBox", "0 0 24 24");
    icon.setAttribute("aria-hidden", "true");
    icon.classList.add("item-icon", file.isDirectory ? "folder-icon" : "file-icon");

    const iconPath = document.createElementNS("http://www.w3.org/2000/svg", "path");
    iconPath.setAttribute(
            "d",
            file.isDirectory
            ? "M3 6.5A1.5 1.5 0 0 1 4.5 5h5l2 2h8A1.5 1.5 0 0 1 21 8.5v9a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 17.5z"
            : "M6 3h8l5 5v13H6z"
    );
    icon.append(iconPath);

    const fileName = document.createElement("span");
    fileName.textContent = file.name;
    nameCell.append(icon, fileName);

    const modifiedCell = document.createElement("span");
    modifiedCell.className = "file-detail";
    modifiedCell.setAttribute("role", "cell");
    const modifiedAt = new Date(file.modifiedAt);
    modifiedCell.textContent = Number.isNaN(modifiedAt.getTime()) ? "Unknown" : new Intl.DateTimeFormat(undefined, { dateStyle: "medium" }).format(modifiedAt);

    const sizeCell = document.createElement("span");
    sizeCell.className = "file-detail";
    sizeCell.setAttribute("role", "cell");
    sizeCell.textContent = formatFileSize(file.size);

    row.append(nameCell, modifiedCell, sizeCell);
    return row;
}

function createDirectorySummary(files) {
    const summary = document.createElement("div");
    summary.className = "directory-summary";
    summary.setAttribute("role", "row");

    const itemCount = document.createElement("span");
    itemCount.setAttribute("role", "cell");
    itemCount.textContent = `${files.length} ${files.length === 1 ? "item" : "items"}`;

    const spacer = document.createElement("span");
    spacer.setAttribute("role", "cell");

    const totalSize = files.reduce((total, file) => total + file.size, 0);
    const size = document.createElement("span");
    size.setAttribute("role", "cell");
    size.textContent = formatFileSize(totalSize);

    summary.append(itemCount, spacer, size);
    return summary;
}

export function showFileListMessage(fileListBody, message) {
    const messageElement = document.createElement("p");
    messageElement.className = "file-list-message";
    messageElement.setAttribute("role", "status");
    messageElement.textContent = message;
    fileListBody.replaceChildren(messageElement);
}

export async function loadFiles(fileListBody, getCurrentSection, getCurrentPathSegments, navigateToPath) {
    const requestedPathSegments = [...getCurrentPathSegments()];
    const requestedBrowserPath = getBrowserPath(requestedPathSegments);
    try {
        const targetFolderId = requestedPathSegments.at(-1)?.id;
        const apiPath = targetFolderId ? `/api/files/${targetFolderId}` : "/api/files";
        const response = await fetch(apiPath);
        if (response.status === 401) {
            window.location.href = "/";
            return;
        }
        if (!response.ok)
            throw new Error(`File request failed with status ${response.status}`);

        const files = await response.json();
        if (!Array.isArray(files))
            throw new Error("The file list response was not an array");

        const rows = files.map((file) => {
            if (
                typeof file.name !== "string" ||
                typeof file.size !== "number" ||
                typeof file.isDirectory !== "boolean" ||
                typeof file.modifiedAt !== "string" ||
                (file.isDirectory && (typeof file.id !== "string" || !/^[1-9]\d*$/.test(file.id)))
            ) {
                throw new Error("The file list response contained an invalid item");
            }
            return createFileRow(file, requestedPathSegments, navigateToPath);
        });

        if (getCurrentSection() !== "all-files" || getBrowserPath(getCurrentPathSegments()) !== requestedBrowserPath)
            return;

        fileListBody.replaceChildren();

        if (rows.length === 0) {
            showFileListMessage(fileListBody, "There are no files here\nCreate new folder or upload content");
            return;
        }

        fileListBody.append(...rows, createDirectorySummary(files));
    }
    catch (error) {
        if (getCurrentSection() !== "all-files" || getBrowserPath(getCurrentPathSegments()) !== requestedBrowserPath)
            return;

        console.error("Unable to load user files:", error);
        showFileListMessage(fileListBody, "Unable to load files\nPlease try again later");
    }
}
