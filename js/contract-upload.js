import { api } from "./api.js";
import { contractLabel, money, scheduleWhen } from "./format.js";

const CONFIDENCE = { high: "confidence-high", check: "confidence-check", none: "confidence-none" };

function dueLabel(row) {
  if (row && row.due) return row.due;
  const rule = row && row.dueRule;
  if (rule && rule.basis === "act") {
    return rule.businessDays ? "по акту, " + rule.businessDays + " банк. дн." : "по акту";
  }
  return "";
}

function numberOrNull(value) {
  const text = String(value || "").trim().replace(/\s/g, "").replace(",", ".");
  if (!text) return null;
  const number = Number(text);
  return Number.isFinite(number) ? number : null;
}

function marked(key, draft) {
  const level = draft.confidence && draft.confidence[key];
  return CONFIDENCE[level] || "";
}

function fileKind(file) {
  const name = (file.name || "").toLowerCase();
  const type = (file.type || "").toLowerCase();
  if (type === "application/pdf" || name.endsWith(".pdf")) return "pdf";
  if (name.endsWith(".xlsx") || type === "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet") return "xlsx";
  if (name.endsWith(".docx") || type === "application/vnd.openxmlformats-officedocument.wordprocessingml.document") return "docx";
  return "";
}

function caption(text) {
  const node = document.createElement("small");
  node.textContent = text;
  return node;
}

function noteText(work) {
  if (!work || work.note == null) return "";
  return String(work.note).trim();
}

function workPrice(work) {
  if (!work) return null;
  if (work.price != null && work.price !== "") return work.price;
  if (work.clientPrice != null && work.clientPrice !== "") return work.clientPrice;
  return null;
}

function quantityText(value) {
  if (value == null || value === "") return "—";
  const number = Number(value);
  if (!Number.isFinite(number)) return String(value);
  return new Intl.NumberFormat("ru-RU", { maximumFractionDigits: 3 }).format(number).replace(/[\u00a0\u202f]/g, " ");
}

function workLine(work) {
  const line = document.createElement("div");
  line.className = "work-edit";
  const title = document.createElement("input");
  title.value = work && work.title ? work.title : "";
  title.setAttribute("aria-label", "Название");
  const unit = document.createElement("input");
  unit.value = work && work.unit ? work.unit : "";
  unit.setAttribute("aria-label", "Единица");
  const quantity = document.createElement("input");
  quantity.inputMode = "decimal";
  quantity.value = work && work.quantity != null ? String(work.quantity) : "";
  quantity.setAttribute("aria-label", "Количество");
  const price = document.createElement("input");
  price.inputMode = "decimal";
  price.value = workPrice(work) == null ? "" : String(workPrice(work));
  price.setAttribute("aria-label", "Цена");
  const remove = document.createElement("button");
  remove.type = "button";
  remove.className = "btn";
  remove.textContent = "Убрать";
  remove.addEventListener("click", function () { line.remove(); });
  line.append(title, unit, quantity, price, remove);
  return line;
}

function scheduleLine(row) {
  const line = document.createElement("div");
  line.className = "schedule-edit";
  const rowTitle = document.createElement("input");
  rowTitle.value = row && row.title ? row.title : "";
  rowTitle.setAttribute("aria-label", "Название платежа");
  const amount = document.createElement("input");
  amount.inputMode = "decimal";
  amount.autocomplete = "off";
  amount.value = row && row.amount != null ? String(row.amount) : "";
  amount.setAttribute("aria-label", "Сумма платежа");
  const due = document.createElement("input");
  due.type = "date";
  due.value = row && row.due ? String(row.due) : "";
  due.setAttribute("aria-label", "Дата платежа");
  const kind = document.createElement("select");
  kind.setAttribute("aria-label", "Вид платежа");
  [["advance", "Аванс"], ["stage", "Этап"], ["final", "Окончательный"]].forEach(function (pair) {
    kind.append(new Option(pair[1], pair[0]));
  });
  kind.value = row && row.kind ? row.kind : "advance";
  const rule = document.createElement("span");
  rule.className = "muted";
  rule.textContent = dueLabel(row);
  due.addEventListener("input", function () {
    rule.textContent = due.value ? "" : dueLabel(row);
  });
  const remove = document.createElement("button");
  remove.type = "button";
  remove.className = "btn";
  remove.textContent = "Убрать";
  remove.addEventListener("click", function () { line.remove(); });
  line.dataset.rule = row && row.dueRule ? JSON.stringify(row.dueRule) : "";
  line.append(rowTitle, amount, due, kind, rule, remove);
  return line;
}

export function appendContractWorks(parent, contract) {
  const works = contract && Array.isArray(contract.works) ? contract.works : [];
  const heading = document.createElement("h3");
  heading.textContent = "Работы · " + contractLabel(contract);
  parent.append(heading);
  if (!works.length) {
    const empty = document.createElement("p");
    empty.textContent = "В этом договоре нет строк работ.";
    parent.append(empty);
    return;
  }
  const table = document.createElement("table");
  table.className = "leads";
  const captionNode = document.createElement("caption");
  captionNode.textContent = "Цены работ этого договора";
  const head = document.createElement("thead");
  const headRow = document.createElement("tr");
  const showNote = works.some(function (work) { return noteText(work) !== ""; });
  const headers = ["Название", "Ед.", "Количество", "Цена"];
  if (showNote) headers.push("Примечание");
  headers.forEach(function (label) {
    const cell = document.createElement("th");
    cell.textContent = label;
    headRow.append(cell);
  });
  head.append(headRow);
  const body = document.createElement("tbody");
  works.forEach(function (work) {
    const row = document.createElement("tr");
    const cells = [
      ["title", "Название", work.title || "—"],
      ["unit", "Ед.", work.unit || "—"],
      ["quantity", "Количество", quantityText(work.quantity)],
      ["price", "Цена", workPrice(work) == null ? "—" : money(workPrice(work))]
    ];
    if (showNote) cells.push(["note", "Примечание", noteText(work) || "—"]);
    cells.forEach(function (pair) {
      const cell = document.createElement("td");
      cell.dataset.label = pair[1];
      cell.textContent = pair[2];
      row.append(cell);
    });
    body.append(row);
  });
  table.append(captionNode, head, body);
  parent.append(table);
}

export function openContractUpload(options) {
  options = options || {};
  const dialog = document.createElement("dialog");
  dialog.className = "dialog-wide";
  const form = document.createElement("form");
  form.className = "dialog-body";
  const title = document.createElement("h2");
  title.textContent = options.addendumOf ? "Допсоглашение" : "Договор";
  const hint = document.createElement("p");
  hint.className = "muted";
  hint.textContent = "PDF, DOCX или Excel .xlsx, не больше 20 МБ. В Excel — договор или акты КС-2 и КС-3. До кнопки «Создать» в карточку и финансы ничего не попадает.";
  const formats = document.createElement("div");
  formats.className = "formats";
  const pdf = document.createElement("button");
  pdf.type = "button";
  pdf.className = "btn";
  pdf.append(document.createTextNode("PDF"), caption("файл .pdf"));
  const docx = document.createElement("button");
  docx.type = "button";
  docx.className = "btn";
  docx.append(document.createTextNode("DOCX"), caption("файл .docx"));
  const excel = document.createElement("button");
  excel.type = "button";
  excel.className = "btn";
  excel.append(document.createTextNode("Excel"), caption("КС-2, КС-3, .xlsx"));
  formats.append(pdf, docx, excel);
  const drop = document.createElement("p");
  drop.className = "drop";
  drop.textContent = "Или перетащите сюда PDF, DOCX или Excel .xlsx.";
  const fileInput = document.createElement("input");
  fileInput.type = "file";
  fileInput.hidden = true;
  const status = document.createElement("p");
  status.className = "note";
  status.hidden = true;
  const review = document.createElement("div");
  review.hidden = true;
  const actions = document.createElement("div");
  actions.className = "dialog-actions";
  const submit = document.createElement("button");
  submit.type = "submit";
  submit.className = "btn btn-primary";
  submit.textContent = "Создать";
  submit.disabled = true;
  const close = document.createElement("button");
  close.type = "button";
  close.className = "btn";
  close.textContent = "Закрыть";
  actions.append(submit, close);
  form.append(title, hint, formats, drop, fileInput, status, review, actions);
  dialog.append(form);
  document.body.append(dialog);
  dialog.showModal();

  let draft = null;
  let localUrl = "";

  function say(text) {
    status.hidden = !text;
    status.textContent = text || "";
  }

  function paint(next) {
    draft = next || {};
    review.hidden = false;
    submit.disabled = false;
    review.replaceChildren();
    const split = document.createElement("div");
    split.className = "review-split";
    const doc = document.createElement("div");
    doc.className = "doc-pane";
    if (localUrl && draft.fileType === "pdf") {
      const frame = document.createElement("iframe");
      frame.title = "Договор";
      frame.src = localUrl;
      doc.append(frame);
    }
    if (draft.fileType === "xlsx") {
      const excelNote = document.createElement("p");
      excelNote.className = "muted";
      excelNote.textContent = "Excel" + (draft.fileName ? ": " + draft.fileName : "") + ". Цены работ этого файла — справа.";
      doc.append(excelNote);
    }
    const text = document.createElement("div");
    text.className = "doc-text";
    const paragraphs = Array.isArray(draft.paragraphs) ? draft.paragraphs : String(draft.text || "").split(/\n+/).filter(Boolean);
    if (!paragraphs.length) {
      const empty = document.createElement("p");
      empty.textContent = draft.scan ? "В файле нет текста, точность ниже." : "Текст документа сервер не прислал.";
      text.append(empty);
    }
    paragraphs.forEach(function (paragraph, index) {
      const row = document.createElement("p");
      row.dataset.paragraph = String(index);
      row.textContent = typeof paragraph === "string" ? paragraph : (paragraph.text || "");
      text.append(row);
    });
    if (draft.scan) {
      const warn = document.createElement("p");
      warn.className = "note teaching";
      warn.textContent = "В файле нет текста, точность ниже.";
      doc.append(warn);
    }
    doc.append(text);
    const fields = document.createElement("div");
    if (draft.compare) {
      const compare = document.createElement("div");
      compare.className = "note";
      const amount = draft.compare.amount;
      if (amount) compare.append(document.createTextNode("Сумма: " + money(amount.was) + " → " + money(amount.now) + ". "));
      const dates = draft.compare.schedule || draft.compare.due;
      if (dates && (dates.was || dates.now)) {
        compare.append(document.createTextNode("Сроки: " + (dates.was || "—") + " → " + (dates.now || "—") + "."));
      }
      fields.append(compare);
    }
    function bind(key, label, value, node) {
      const wrap = document.createElement("div");
      wrap.className = "field";
      const name = document.createElement("label");
      name.textContent = label;
      const mark = marked(key, draft);
      if (mark) node.classList.add(mark);
      node.dataset.key = key;
      node.value = value == null ? "" : String(value);
      node.addEventListener("focus", function () {
        const source = draft.source && draft.source[key];
        text.querySelectorAll(".is-marked").forEach(function (item) { item.classList.remove("is-marked"); });
        if (!source) return;
        const target = text.querySelector('[data-paragraph="' + source.paragraph + '"]');
        if (target) {
          target.classList.add("is-marked");
          target.scrollIntoView({ block: "nearest" });
        }
      });
      wrap.append(name, node);
      fields.append(wrap);
      return node;
    }
    const dateValue = draft.date == null ? "" : String(draft.date);
    const dateNode = document.createElement("input");
    if (!dateValue || /^\d{4}-\d{2}-\d{2}$/.test(dateValue)) dateNode.type = "date";
    const amountNode = document.createElement("input");
    amountNode.inputMode = "decimal";
    amountNode.autocomplete = "off";
    bind("number", "Номер", draft.number, document.createElement("input"));
    bind("date", "Дата", dateValue, dateNode);
    bind("subject", "Предмет", draft.subject, document.createElement("input"));
    bind("amount", "Сумма, ₽", draft.amount, amountNode);
    const amountHint = document.createElement("p");
    amountHint.className = "muted";
    amountHint.textContent = "Сумму впишите сами. Экран строки работ и график не складывает.";
    fields.append(amountHint);
    bind("vat", "НДС", draft.vat, document.createElement("input"));
    const partyTitle = document.createElement("h3");
    partyTitle.textContent = "Сторона";
    fields.append(partyTitle);
    const client = draft.client || {};
    bind("client.name", "Клиент", client.name, document.createElement("input"));
    bind("client.inn", "ИНН", client.inn, document.createElement("input"));
    bind("client.kpp", "КПП", client.kpp, document.createElement("input"));
    bind("client.ogrn", "ОГРН", client.ogrn, document.createElement("input"));
    bind("client.address", "Адрес стороны", client.address, document.createElement("input"));
    bind("client.signatory", "Подписант", client.signatory, document.createElement("input"));
    bind("object.address", "Объект", draft.object && draft.object.address, document.createElement("input"));
    const scheduleTitle = document.createElement("h3");
    scheduleTitle.textContent = "График";
    const scheduleHint = document.createElement("p");
    scheduleHint.className = "muted";
    scheduleHint.textContent = "Название, сумма, дата и вид платежа. В сумму договора график сам не входит.";
    const schedule = document.createElement("div");
    schedule.className = "schedule-edit-list";
    const sourceSchedule = Array.isArray(draft.schedule) && draft.schedule.length
      ? draft.schedule
      : [{ title: "", kind: "advance", amount: null, due: null }];
    sourceSchedule.forEach(function (row, index) {
      const line = scheduleLine(row);
      const amount = line.querySelectorAll("input")[1];
      const scheduleMark = marked("schedule." + index + ".amount", draft);
      if (scheduleMark && amount) amount.classList.add(scheduleMark);
      schedule.append(line);
    });
    const addPayment = document.createElement("button");
    addPayment.type = "button";
    addPayment.className = "btn";
    addPayment.textContent = "Добавить платёж";
    addPayment.addEventListener("click", function () {
      schedule.append(scheduleLine(null));
    });
    fields.append(scheduleTitle, scheduleHint, schedule, addPayment);
    const worksTitle = document.createElement("h3");
    worksTitle.textContent = "Работы этого договора";
    const worksHint = document.createElement("p");
    worksHint.className = "muted";
    worksHint.textContent = "Название, единица, количество и цена. Эти правки сумму договора не меняют.";
    const works = document.createElement("div");
    works.className = "works-edit";
    const sourceWorks = Array.isArray(draft.works) ? draft.works : [];
    if (!sourceWorks.length) {
      const emptyWorks = document.createElement("p");
      emptyWorks.textContent = "В этом файле нет строк работ.";
      works.append(emptyWorks);
    }
    sourceWorks.forEach(function (work) { works.append(workLine(work)); });
    const addWork = document.createElement("button");
    addWork.type = "button";
    addWork.className = "btn";
    addWork.textContent = "Добавить строку";
    addWork.addEventListener("click", function () {
      const empty = works.querySelector("p");
      if (empty) empty.remove();
      works.append(workLine(null));
    });
    fields.append(worksTitle, worksHint, works, addWork);
    split.append(doc, fields);
    review.append(split);
  }

  async function send(file) {
    say("");
    const kind = fileKind(file);
    if (!kind) {
      say((file.name || "").toLowerCase().endsWith(".xls") ? "Нужен файл .xlsx, не .xls." : "Нужен PDF, DOCX или Excel .xlsx.");
      return;
    }
    if (file.size > 20 * 1024 * 1024) {
      say("Файл больше 20 МБ.");
      return;
    }
    if (localUrl) URL.revokeObjectURL(localUrl);
    localUrl = URL.createObjectURL(file);
    const body = new FormData();
    body.append("file", file, file.name);
    if (options.clientId) body.append("clientId", String(options.clientId));
    if (options.leadId) body.append("leadId", String(options.leadId));
    if (options.addendumOf) body.append("addendumOf", String(options.addendumOf));
    submit.disabled = true;
    submit.textContent = "Читаем документ…";
    try {
      const response = await api("/api/contracts", { method: "POST", body: body });
      const payload = await response.json().catch(function () { return {}; });
      if (response.status === 401) {
        location.replace("login.html");
        return;
      }
      if (response.status === 409) {
        say("Такой договор уже загружен.");
        return;
      }
      if (response.status === 400) {
        say("Документ не читается. Введите поля вручную.");
        paint({ fileType: kind, fileName: file.name, scan: true, works: [], schedule: [{ title: "", kind: "advance", amount: null, due: null }] });
        return;
      }
      if (!response.ok) {
        say("Сервер пока не принял договор.");
        return;
      }
      payload.fileType = kind;
      payload.fileName = file.name;
      paint(payload);
    } catch {
      say("Не удалось загрузить файл.");
    } finally {
      submit.disabled = review.hidden;
      submit.textContent = "Создать";
    }
  }

  function choose(accept) {
    fileInput.accept = accept;
    fileInput.value = "";
    fileInput.click();
  }
  pdf.addEventListener("click", function () { choose(".pdf,application/pdf"); });
  docx.addEventListener("click", function () { choose(".docx,application/vnd.openxmlformats-officedocument.wordprocessingml.document"); });
  excel.addEventListener("click", function () {
    choose(".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
  });
  fileInput.addEventListener("change", function () {
    if (fileInput.files[0]) send(fileInput.files[0]);
  });
  ["dragenter", "dragover"].forEach(function (name) {
    drop.addEventListener(name, function (event) {
      event.preventDefault();
      drop.classList.add("is-over");
    });
  });
  ["dragleave", "drop"].forEach(function (name) {
    drop.addEventListener(name, function (event) {
      event.preventDefault();
      drop.classList.remove("is-over");
    });
  });
  drop.addEventListener("drop", function (event) {
    const file = event.dataTransfer && event.dataTransfer.files[0];
    if (file) send(file);
  });
  close.addEventListener("click", function () { dialog.close(); });
  dialog.addEventListener("close", function () {
    if (localUrl) URL.revokeObjectURL(localUrl);
    dialog.remove();
  });

  form.addEventListener("submit", async function (event) {
    event.preventDefault();
    if (!draft) return;
    const schedule = [...review.querySelectorAll(".schedule-edit")].map(function (line) {
      const nodes = line.querySelectorAll("input, select");
      let dueRule = null;
      if (line.dataset.rule) {
        try { dueRule = JSON.parse(line.dataset.rule); } catch { dueRule = null; }
      }
      return {
        title: nodes[0].value.trim(),
        amount: numberOrNull(nodes[1].value),
        due: nodes[2].value || null,
        kind: nodes[3].value,
        dueRule: nodes[2].value ? null : dueRule
      };
    }).filter(function (row) {
      return row.title || row.amount != null || row.due || (row.kind && row.kind !== "advance");
    });
    const values = {};
    review.querySelectorAll("[data-key]").forEach(function (node) {
      values[node.dataset.key] = node.value.trim();
    });
    const body = {
      clientId: options.clientId || null,
      leadId: options.leadId || null,
      addendumOf: options.addendumOf || null,
      schedule: schedule,
      number: values.number,
      date: values.date || null,
      subject: values.subject,
      amount: numberOrNull(values.amount),
      vat: numberOrNull(values.vat),
      client: {
        name: values["client.name"],
        inn: values["client.inn"],
        kpp: values["client.kpp"],
        ogrn: values["client.ogrn"],
        address: values["client.address"],
        signatory: values["client.signatory"]
      },
      object: { address: values["object.address"] }
    };
    body.works = [...review.querySelectorAll(".work-edit")].map(function (line) {
      const nodes = line.querySelectorAll("input");
      return {
        title: nodes[0].value.trim(),
        unit: nodes[1].value.trim(),
        quantity: numberOrNull(nodes[2].value),
        price: numberOrNull(nodes[3].value)
      };
    }).filter(function (row) {
      return row.title || row.unit || row.quantity != null || row.price != null;
    });
    submit.disabled = true;
    try {
      const path = draft.id ? "/api/contracts/" + draft.id : "/api/contracts";
      const response = await api(path, { method: draft.id ? "PATCH" : "POST", body: JSON.stringify(body) });
      const payload = await response.json().catch(function () { return {}; });
      if (response.status === 409) {
        say("Такой договор уже загружен.");
        return;
      }
      if (!response.ok) {
        say("Не удалось записать договор.");
        return;
      }
      dialog.close();
      const clientId = payload.clientId || options.clientId;
      if (clientId && !options.stay) location.href = "client.html?id=" + clientId + "&tab=contracts";
      else if (options.onDone) options.onDone();
    } catch {
      say("Не удалось записать договор.");
    } finally {
      submit.disabled = false;
    }
  });
}

export function contractBlock(contract, onAddendum) {
  const block = document.createElement("article");
  block.className = "panel";
  const title = document.createElement("h3");
  title.textContent = contractLabel(contract);
  block.append(title);
  const party = contract.client || {};
  const object = contract.object || {};
  [
    ["Сумма", contract.amount == null ? "—" : money(contract.amount)],
    ["Клиент", party.name || contract.clientName || "—"],
    ["ИНН", party.inn || "—"],
    ["Объект", object.address || contract.objectAddress || "—"]
  ].forEach(function (pair) {
    const row = document.createElement("p");
    row.textContent = pair[0] + ": " + pair[1];
    block.append(row);
  });
  const list = document.createElement("ul");
  (contract.schedule || []).forEach(function (row) {
    const item = document.createElement("li");
    item.textContent = (row.title || "Платёж") + " · " + (row.amount == null ? "—" : money(row.amount)) + " · " + scheduleWhen(row);
    list.append(item);
  });
  block.append(list);
  appendContractWorks(block, contract);
  if (onAddendum && contract.id) {
    const button = document.createElement("button");
    button.type = "button";
    button.className = "btn";
    button.textContent = "Допсоглашение";
    button.addEventListener("click", function () { onAddendum(contract.id); });
    block.append(button);
  }
  return block;
}
