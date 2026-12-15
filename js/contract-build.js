import { api, errorCode } from "./api.js";
import { money } from "./format.js";

let openDialog = null;

function decimal(value, scale) {
  const text = String(value == null ? "" : value).trim().replace(/[\s\u00a0]/g, "").replace(",", ".");
  if (!text) return { empty: true };
  if (!/^(?:\d+(?:\.\d+)?|\.\d+)$/.test(text)) return { invalid: true };
  const fraction = text.split(".")[1] || "";
  if (fraction.length > scale) return { scale: true };
  const number = Number(text);
  if (!Number.isFinite(number)) return { invalid: true };
  return { value: number };
}

function asPrice(value) {
  if (value == null || value === "") return null;
  if (typeof value === "number") return Number.isFinite(value) ? value : null;
  const parsed = decimal(value, 2);
  return parsed.value == null ? null : parsed.value;
}

function rowOf(item) {
  if (!item || typeof item !== "object") return null;
  const title = String(item.title || "").trim();
  if (!title) return null;
  return {
    title: title,
    unit: item.unit == null ? "" : String(item.unit).trim(),
    price: asPrice(item.price),
    contract: String(item.contract || "").trim(),
    file: String(item.file || "").trim(),
    client: String(item.client || "").trim(),
    inn: String(item.inn || "").trim()
  };
}

function rowMeta(row) {
  const parts = [];
  if (row.unit) parts.push(row.unit);
  parts.push(row.price == null ? "цена не указана" : money(row.price));
  if (row.contract) parts.push("договор " + row.contract);
  if (row.file) parts.push(row.file);
  return parts.join(" · ");
}

function fileHref(value) {
  if (typeof value !== "string" || !value.startsWith("/api/contracts/")) return "";
  if (value.includes("://") || value.includes("\\") || value.includes(" ")) return "";
  return value;
}

function draftIdOf(payload) {
  const id = payload && payload.id;
  if (typeof id === "number" && Number.isInteger(id) && id > 0) return id;
  if (typeof id === "string" && /^\d+$/.test(id)) return Number(id);
  return null;
}

export function openContractBuild(options) {
  options = options || {};
  if (openDialog) openDialog.close();

  const dialog = document.createElement("dialog");
  dialog.className = "dialog-wide";
  openDialog = dialog;
  const form = document.createElement("form");
  form.className = "dialog-body";
  form.autocomplete = "off";
  const title = document.createElement("h2");
  title.textContent = "Собрать договор";
  const hint = document.createElement("p");
  hint.className = "muted";
  hint.textContent = "Выберите работы из общего прайса, укажите количество и при желании свою цену и примечание. Сумму считает сервер. До отметки «подписан клиентом» договор в карточку, на объект и в финансы не попадает.";

  let seq = 0;
  function nextId(name) {
    seq += 1;
    return "build-" + name + "-" + seq;
  }

  function labeled(text, control) {
    const wrap = document.createElement("div");
    wrap.className = "field";
    const label = document.createElement("label");
    control.id = nextId("field");
    label.htmlFor = control.id;
    label.textContent = text;
    wrap.append(label, control);
    return { wrap: wrap, control: control };
  }

  const numberInput = document.createElement("input");
  numberInput.autocomplete = "off";
  numberInput.required = true;
  const dateInput = document.createElement("input");
  dateInput.type = "date";
  const subjectInput = document.createElement("input");
  subjectInput.autocomplete = "off";
  const objectSelect = document.createElement("select");
  objectSelect.append(new Option("Адрес ниже", ""));
  const objectField = labeled("Объект клиента", objectSelect);
  objectField.wrap.hidden = true;
  const addressInput = document.createElement("input");
  addressInput.autocomplete = "street-address";
  addressInput.value = options.address ? String(options.address) : "";

  const headFields = document.createElement("div");
  headFields.className = "build-head";
  headFields.append(
    labeled("Номер", numberInput).wrap,
    labeled("Дата", dateInput).wrap,
    labeled("Предмет", subjectInput).wrap
  );

  const catalogTitle = document.createElement("h3");
  catalogTitle.textContent = "Общий прайс";
  const search = document.createElement("input");
  search.type = "search";
  search.placeholder = "Название, договор или файл";
  search.setAttribute("aria-label", "Поиск по общему прайсу");
  const searchField = labeled("Найти работу", search);
  const catalogStatus = document.createElement("p");
  catalogStatus.className = "muted";
  catalogStatus.setAttribute("role", "status");
  const catalog = document.createElement("div");
  catalog.className = "price-catalog";
  catalog.hidden = true;

  const linesTitle = document.createElement("h3");
  linesTitle.textContent = "Строки договора";
  const lines = document.createElement("div");
  lines.className = "build-lines";
  const addCustom = document.createElement("button");
  addCustom.type = "button";
  addCustom.className = "btn";
  addCustom.textContent = "Своя строка";

  const status = document.createElement("p");
  status.className = "note";
  status.setAttribute("role", "status");
  status.hidden = true;

  const signBox = document.createElement("div");
  signBox.hidden = true;
  const files = document.createElement("div");
  files.className = "file-links";
  const signed = document.createElement("input");
  signed.type = "checkbox";
  const signedLabel = document.createElement("label");
  signedLabel.className = "check-line";
  signedLabel.append(signed, document.createTextNode("Подписан клиентом"));
  const signButton = document.createElement("button");
  signButton.type = "button";
  signButton.className = "btn btn-primary";
  signButton.textContent = "Подписан клиентом";
  signButton.disabled = true;
  signBox.append(files, signedLabel, signButton);

  const actions = document.createElement("div");
  actions.className = "dialog-actions";
  const submit = document.createElement("button");
  submit.type = "submit";
  submit.className = "btn btn-primary";
  submit.textContent = "Собрать";
  const close = document.createElement("button");
  close.type = "button";
  close.className = "btn";
  close.textContent = "Закрыть";
  actions.append(submit, close);

  form.append(
    title,
    hint,
    headFields,
    objectField.wrap,
    labeled("Адрес объекта", addressInput).wrap,
    catalogTitle,
    searchField.wrap,
    catalogStatus,
    catalog,
    linesTitle,
    lines,
    addCustom,
    status,
    signBox,
    actions
  );
  dialog.append(form);
  document.body.append(dialog);
  dialog.showModal();
  numberInput.focus();

  let rows = [];
  let draftId = null;
  let building = false;
  let pendingStale = false;

  function say(text) {
    status.hidden = !text;
    status.textContent = text || "";
  }

  function catalogSay(text) {
    catalogStatus.hidden = !text;
    catalogStatus.textContent = text || "";
  }

  function markStale() {
    if (draftId == null) return;
    draftId = null;
    submit.disabled = false;
    signBox.hidden = true;
    signed.checked = false;
    signButton.disabled = true;
    say("Строки изменились. Соберите договор ещё раз.");
  }

  function touch() {
    if (building) pendingStale = true;
    markStale();
  }

  function renderCatalog() {
    catalog.replaceChildren();
    const query = search.value.trim().toLowerCase().split(/\s+/).filter(Boolean);
    const shown = rows.filter(function (row) {
      const hay = [row.title, row.unit, row.contract, row.file, row.client, row.inn].join("\n").toLowerCase();
      return query.every(function (token) { return hay.indexOf(token) >= 0; });
    });
    if (!shown.length) {
      catalog.hidden = true;
      catalogSay(rows.length ? "Ничего не найдено." : "В общем прайсе пока нет строк.");
      return;
    }
    catalog.hidden = false;
    catalogSay("");
    shown.forEach(function (row) {
      const button = document.createElement("button");
      button.type = "button";
      button.className = "btn price-row";
      const name = document.createElement("span");
      name.textContent = row.title;
      const meta = document.createElement("small");
      meta.textContent = rowMeta(row);
      button.append(name, meta);
      button.addEventListener("click", function () {
        addCatalogLine(row);
      });
      catalog.append(button);
    });
  }

  function quantityField() {
    const input = document.createElement("input");
    input.inputMode = "decimal";
    input.autocomplete = "off";
    input.setAttribute("aria-label", "Количество");
    return labeled("Количество", input);
  }

  function priceField() {
    const input = document.createElement("input");
    input.inputMode = "decimal";
    input.autocomplete = "off";
    input.placeholder = "если нужна другая";
    input.setAttribute("aria-label", "Своя цена");
    return labeled("Своя цена", input);
  }

  function noteField() {
    const input = document.createElement("input");
    input.autocomplete = "off";
    input.setAttribute("aria-label", "Примечание");
    return labeled("Примечание", input);
  }

  function removeButton(line) {
    const button = document.createElement("button");
    button.type = "button";
    button.className = "btn";
    button.textContent = "Убрать";
    button.addEventListener("click", function () {
      line.remove();
      touch();
    });
    return button;
  }

  function addCatalogLine(row) {
    const line = document.createElement("article");
    line.className = "build-line";
    line.sourceRow = row;
    const heading = document.createElement("p");
    heading.className = "line-title";
    heading.textContent = row.title;
    const about = document.createElement("p");
    about.className = "muted";
    const aboutParts = [];
    if (row.unit) aboutParts.push(row.unit);
    if (row.contract) aboutParts.push("договор " + row.contract);
    if (row.file) aboutParts.push(row.file);
    aboutParts.push(row.price == null ? "в прайсе цены нет" : "цена прайса " + money(row.price));
    about.textContent = aboutParts.join(" · ");
    const fields = document.createElement("div");
    fields.className = "line-fields";
    const quantity = quantityField();
    const price = priceField();
    const note = noteField();
    fields.append(quantity.wrap, price.wrap, note.wrap);
    line.append(heading, about, fields, removeButton(line));
    lines.append(line);
    touch();
    quantity.control.focus();
  }

  function addCustomLine() {
    const line = document.createElement("article");
    line.className = "build-line custom";
    const fields = document.createElement("div");
    fields.className = "line-fields";
    const titleInput = document.createElement("input");
    titleInput.autocomplete = "off";
    const unitInput = document.createElement("input");
    unitInput.autocomplete = "off";
    const quantity = quantityField();
    const priceInput = document.createElement("input");
    priceInput.inputMode = "decimal";
    priceInput.autocomplete = "off";
    priceInput.setAttribute("aria-label", "Цена");
    const note = noteField();
    fields.append(
      labeled("Название", titleInput).wrap,
      labeled("Единица", unitInput).wrap,
      quantity.wrap,
      labeled("Цена", priceInput).wrap,
      note.wrap
    );
    line.append(fields, removeButton(line));
    lines.append(line);
    touch();
    titleInput.focus();
  }

  function readNote(input) {
    const text = input.value.trim();
    return text || null;
  }

  function collect() {
    const number = numberInput.value.trim();
    if (!number) {
      say("Укажите номер договора.");
      numberInput.focus();
      return null;
    }
    const clientId = Number(options.clientId);
    if (!Number.isInteger(clientId) || clientId <= 0) {
      say("Не указан клиент.");
      return null;
    }
    const built = [];
    const nodes = [...lines.querySelectorAll(".build-line")];
    if (!nodes.length) {
      say("Добавьте работу из общего прайса или свою строку.");
      return null;
    }
    for (const line of nodes) {
      if (line.sourceRow) {
        const source = line.sourceRow;
        const inputs = line.querySelectorAll("input");
        const quantity = decimal(inputs[0].value, 3);
        const own = decimal(inputs[1].value, 2);
        if (quantity.empty) {
          say("Укажите количество: " + source.title + ".");
          inputs[0].focus();
          return null;
        }
        if (quantity.invalid) {
          say("Количество должно быть числом: " + source.title + ".");
          inputs[0].focus();
          return null;
        }
        if (quantity.scale) {
          say("Количество — не больше трёх знаков после запятой.");
          inputs[0].focus();
          return null;
        }
        if (own.invalid) {
          say("Своя цена должна быть числом: " + source.title + ".");
          inputs[1].focus();
          return null;
        }
        if (own.scale) {
          say("Цена — рубли и копейки.");
          inputs[1].focus();
          return null;
        }
        if (own.empty && source.price == null) {
          say("Укажите цену: в прайсе её нет.");
          inputs[1].focus();
          return null;
        }
        built.push({
          title: source.title,
          unit: source.unit,
          quantity: quantity.value,
          price: own.empty ? null : own.value,
          note: readNote(inputs[2]),
          source: {
            contract: source.contract || null,
            file: source.file || null,
            price: source.price,
            client: source.client || null,
            inn: source.inn || null
          }
        });
        continue;
      }
      const inputs = line.querySelectorAll("input");
      const customTitle = inputs[0].value.trim();
      const unit = inputs[1].value.trim();
      const quantity = decimal(inputs[2].value, 3);
      const price = decimal(inputs[3].value, 2);
      if (!customTitle) {
        say("У своей строки нужно название.");
        inputs[0].focus();
        return null;
      }
      if (quantity.empty || quantity.invalid) {
        say(quantity.invalid ? "Количество должно быть числом: " + customTitle + "." : "Укажите количество: " + customTitle + ".");
        inputs[2].focus();
        return null;
      }
      if (quantity.scale) {
        say("Количество — не больше трёх знаков после запятой.");
        inputs[2].focus();
        return null;
      }
      if (price.empty) {
        say("У своей строки нужна цена.");
        inputs[3].focus();
        return null;
      }
      if (price.invalid) {
        say("Цена должна быть числом: " + customTitle + ".");
        inputs[3].focus();
        return null;
      }
      if (price.scale) {
        say("Цена — рубли и копейки.");
        inputs[3].focus();
        return null;
      }
      built.push({
        title: customTitle,
        unit: unit,
        quantity: quantity.value,
        price: price.value,
        note: readNote(inputs[4]),
        source: null
      });
    }
    return {
      clientId: clientId,
      number: number,
      date: dateInput.value || null,
      subject: subjectInput.value.trim() || null,
      object: { address: addressInput.value.trim() || null },
      lines: built
    };
  }

  function showFiles(payload) {
    files.replaceChildren();
    const pdf = fileHref(payload.files && payload.files.pdf || payload.pdf);
    const docx = fileHref(payload.files && payload.files.docx || payload.docx);
    if (!pdf && !docx) {
      const empty = document.createElement("p");
      empty.textContent = "Сервер не прислал ссылки на PDF и DOCX.";
      files.append(empty);
      return;
    }
    if (pdf) {
      const link = document.createElement("a");
      link.href = pdf;
      link.target = "_blank";
      link.rel = "noopener";
      link.textContent = "PDF";
      files.append(link);
    }
    if (docx) {
      const link = document.createElement("a");
      link.href = docx;
      link.target = "_blank";
      link.rel = "noopener";
      link.textContent = "DOCX";
      files.append(link);
    }
  }

  async function loadCatalog() {
    catalogSay("Читаем общий прайс…");
    try {
      const response = await api("/api/contracts/price?format=json");
      if (response.status === 401) {
        location.replace("login.html");
        return;
      }
      if (response.status === 403) {
        catalogSay("Нет доступа к общему прайсу.");
        return;
      }
      const type = response.headers.get("Content-Type") || "";
      if (!response.ok || !type.includes("json")) {
        catalogSay("Список общего прайса сервер ещё не отдаёт.");
        return;
      }
      const payload = await response.json();
      const list = Array.isArray(payload) ? payload : payload && payload.rows;
      if (!Array.isArray(list)) {
        catalogSay("Список общего прайса сервер ещё не отдаёт.");
        return;
      }
      rows = list.map(rowOf).filter(Boolean);
      renderCatalog();
    } catch {
      catalogSay("Не удалось прочитать общий прайс.");
    }
  }

  async function loadObjects() {
    if (!options.clientId) return;
    try {
      const response = await api("/api/objects?client=" + encodeURIComponent(options.clientId));
      if (!response.ok) return;
      const payload = await response.json();
      const list = (Array.isArray(payload) ? payload : (payload.objects || [])).filter(function (item) {
        return item && item.address;
      });
      if (draftId != null || addressInput.dataset.touched === "1") return;
      if (list.length === 1) {
        addressInput.value = list[0].address;
        return;
      }
      if (list.length > 1) {
        list.forEach(function (item) {
          objectSelect.append(new Option(item.address, item.address));
        });
        objectField.wrap.hidden = false;
      }
    } catch {
      /* адрес остаётся тем, что уже введён */
    }
  }

  search.addEventListener("input", renderCatalog);
  search.addEventListener("keydown", function (event) {
    if (event.key === "Enter") event.preventDefault();
  });
  addCustom.addEventListener("click", addCustomLine);
  addressInput.addEventListener("input", function () {
    addressInput.dataset.touched = "1";
  });
  objectSelect.addEventListener("change", function () {
    if (!objectSelect.value) return;
    addressInput.value = objectSelect.value;
    addressInput.dataset.touched = "1";
    touch();
  });
  form.addEventListener("input", function (event) {
    if (event.target === search || event.target === signed || event.target === objectSelect) return;
    touch();
  });
  signed.addEventListener("change", function () {
    signButton.disabled = !signed.checked || draftId == null;
  });
  close.addEventListener("click", function () { dialog.close(); });
  dialog.addEventListener("close", function () {
    if (openDialog === dialog) openDialog = null;
    dialog.remove();
  });

  form.addEventListener("submit", async function (event) {
    event.preventDefault();
    const body = collect();
    if (!body) return;
    submit.disabled = true;
    const label = submit.textContent;
    submit.textContent = "Собираем…";
    pendingStale = false;
    building = true;
    try {
      const response = await api("/api/contracts/build", {
        method: "POST",
        body: JSON.stringify(body)
      });
      if (response.status === 401) {
        location.replace("login.html");
        return;
      }
      if (!response.ok) {
        const code = await errorCode(response);
        say(buildProblem(response.status, code));
        return;
      }
      const payload = await response.json().catch(function () { return {}; });
      if (!dialog.isConnected) return;
      const id = draftIdOf(payload);
      if (!id) {
        say("Сервер не прислал черновик.");
        return;
      }
      draftId = id;
      if (pendingStale) {
        pendingStale = false;
        markStale();
        return;
      }
      showFiles(payload);
      signed.checked = false;
      signButton.disabled = true;
      signBox.hidden = false;
      say("Черновик собран. В карточке, на объекте и в финансах его ещё нет.");
    } catch {
      say("Нет сети.");
    } finally {
      building = false;
      submit.textContent = label;
      if (draftId == null) submit.disabled = false;
    }
  });

  signButton.addEventListener("click", async function () {
    if (draftId == null || !signed.checked) return;
    const id = draftId;
    signButton.disabled = true;
    try {
      const response = await api("/api/contracts/" + id + "/sign", {
        method: "POST",
        body: JSON.stringify({ signed: true })
      });
      if (response.status === 401) {
        location.replace("login.html");
        return;
      }
      if (!response.ok) {
        const code = await errorCode(response);
        say(signProblem(response.status, code));
        signButton.disabled = !signed.checked;
        return;
      }
      dialog.close();
      if (options.onSigned) options.onSigned();
    } catch {
      say("Нет сети.");
      signButton.disabled = !signed.checked;
    }
  });

  loadCatalog();
  loadObjects();
}

function buildProblem(status, code) {
  if (status === 409 || code === "duplicate") return "Такой номер уже есть.";
  if (status === 403 || code === "role") return "Нет права собирать договор.";
  if (code === "number") return "Укажите номер, которого ещё нет.";
  if (code === "quantity") return "Укажите количество.";
  if (code === "price") return "У своей строки нужна цена.";
  if (code === "title") return "У строки нужно название.";
  if (code === "lines") return "Добавьте хотя бы одну строку.";
  if (code === "client") return "Клиент не найден.";
  if (status === 404 || status === 405 || status === 415 || status === 501) return "Сервер ещё не собирает договор из работ.";
  return "Не удалось собрать договор.";
}

function signProblem(status, code) {
  if (status === 403 || code === "role") return "Нет права отмечать договор.";
  if (status === 409 || code === "signed") return "Договор уже в учёте.";
  if (status === 404) return "Черновик не найден.";
  return "Не удалось записать договор в учёт.";
}
