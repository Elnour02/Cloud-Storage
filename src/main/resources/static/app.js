async function loadFiles() {

    const fileList = document.getElementById("file-list");

    try {
        const response = await fetch("/api/files");

        if (!response.ok)
            throw new Error("Failed to load files");

        const files = await response.json();

        fileList.innerHTML = "";

        const container = document.createElement("div");
        container.className = "file-list";

        for (const file of files) {
            const element = document.createElement("div");
            element.className = "file";

            const icon = document.createElement("span");
            icon.className = "file-icon";

            icon.textContent = file.directory ? "📁" : "📄";

            const name = document.createElement("span");
            name.className = "file-name";

            name.textContent = file.name;

            if (file.directory)
                name.classList.add("directory");

            element.appendChild(icon);
            element.appendChild(name);

            container.appendChild(element);
        }

        fileList.appendChild(container);
    } 
    catch (error) {
        fileList.innerHTML = `
            <div class="error">
                Could not load storage contents.
            </div>
        `;

        console.error(error);
    }
}

loadFiles();