import { api, bindLogout, requireOwner } from "./api.js";
import { contractLabel, money, scheduleWhen } from "./format.js";
import { contractBlock } from "./contract-upload.js";
import { OBJECT_STATUSES, objectStatus } from "./object-status.js";
import { renderPriceVersions } from "./price-versions.js";

const params = new URLSearchParams(location.search);
const id = Number(params.get("id"));
const tab = params.get("tab") || "overview";
const banner = document.getElementById("banner");
const skeleton = document.getElementById("skeleton");
const card = document.getElementById("card");
let object = null;

function sumText(value) {
  if (value == null || value === "") return "—";
  return money(value);
}

function showTab(name) {
  ["overview", "expenses", "people", "acts", "totals", "contracts", "payments", "costs", "price"].forEach(function (key) {
    document.getElementById("panel-" + key).hidden = key !== name;
  });
  document.querySelectorAll("#tabs a").forEach(function (link) {
    const next = new URLSearchParams();
    next.set("id", String(id));
    next.set("tab", link.dataset.tab);
    link.href = "object.html?" + next.toString();
    if (link.dataset.tab === name) link.setAttribute("aria-current", "page");
    else link.removeAttribute("aria-current");
  });
}

function render() {
  document.getElementById("card-title").textContent = object.address || "Объект";
  document.getElementById("card-status").textContent = objectStatus(object.status);
  const overview = document.getElementById("panel-overview");
  overview.replaceChildren();
  const form = document.createElement("form");
  form.className = "form-grid";
  const address = document.createElement("input");
  address.value = object.address || "";
  const kind = document.createElement("input");
  kind.value = object.type || "";
  const area = document.createElement("input");
  area.value = object.area == null ? "" : String(object.area);
  const status = document.createElement("select");
  OBJECT_STATUSES.forEach(function (pair) { status.append(new Option(pair[1], pair[0])); });
  status.value = object.status || "prep";
  [["Адрес", address], ["Тип", kind], ["Площадь, м²", area], ["Статус", status]].forEach(function (pair) {
    const wrap = document.createElement("div");
    wrap.className = "field";
    const label = document.createElement("label");
    label.textContent = pair[0];
    wrap.append(label, pair[1]);
    form.append(wrap);
  });
  overview.append(form);
  const photos = document.createElement("div");
  photos.className = "photos";
  const pictures = Array.isArray(object.photos) && object.photos.length ? object.photos : (object.leadPhotos || []);
  pictures.forEach(function (photo) {
    const image = document.createElement("img");
    image.alt = "Фото объекта";
    image.src = photo.url || photo;
    photos.append(image);
  });
  if (!pictures.length && object.leadId) {
    const image = document.createElement("img");
    image.alt = "Фото из заявки";
    image.src = "/api/leads/" + object.leadId + "/photos";
    image.hidden = true;
    photos.append(image);
  }
  overview.append(photos);
  document.getElementById("save").onclick = async function () {
    const response = await api("/api/objects/" + id, {
      method: "PATCH",
      body: JSON.stringify({
        address: address.value.trim(),
        type: kind.value.trim(),
        area: area.value.trim() || null,
        status: status.value
      })
    });
    banner.hidden = response.ok;
    banner.textContent = response.ok ? "" : "Не удалось сохранить.";
    if (response.ok) document.getElementById("card-status").textContent = objectStatus(status.value);
  };

  const contracts = document.getElementById("panel-contracts");
  contracts.replaceChildren();
  const list = object.contracts || [];
  if (!list.length) contracts.textContent = "Договоров пока нет.";
  list.forEach(function (item) { contracts.append(contractBlock(item)); });

  const payments = document.getElementById("panel-payments");
  payments.replaceChildren();
  let any = false;
  list.forEach(function (contract) {
    (contract.schedule || []).forEach(function (row) {
      any = true;
      const line = document.createElement("p");
      line.textContent = contractLabel(contract) + " · " + (row.title || "Платёж")
        + " · " + sumText(row.amount) + " · " + scheduleWhen(row);
      payments.append(line);
    });
    (contract.addenda || []).forEach(function (addendum) {
      const line = document.createElement("p");
      line.textContent = "Допсоглашение " + (addendum.number || "") + (addendum.amount == null ? "" : " · " + sumText(addendum.amount));
      payments.append(line);
    });
  });
  if (!any) payments.textContent = "Графика платежей нет.";
  const costs = document.getElementById("panel-costs");
  costs.replaceChildren();
  const lines = object.costs || [];
  if (object.threshold != null) {
    const note = document.createElement("p");
    note.className = "muted";
    note.textContent = "Порог отклонения " + object.threshold + " %.";
    costs.append(note);
  }
  if (!lines.length) {
    const empty = document.createElement("p");
    empty.textContent = "Себестоимости по объекту нет.";
    costs.append(empty);
  }
  lines.forEach(function (line) {
    const row = document.createElement("p");
    if (line.over) row.className = "late";
    row.textContent = (line.title || "Позиция")
      + " · план " + (line.plan == null ? "—" : line.plan)
      + " · факт " + (line.fact == null ? "—" : line.fact)
      + " · отклонение " + (line.deviation == null ? "—" : line.deviation + " %");
    costs.append(row);
  });
  const labor = object.labor || [];
  if (labor.length) {
    const title = document.createElement("h3");
    title.textContent = "Зарплата в себестоимости";
    costs.append(title);
    labor.forEach(function (item) {
      const row = document.createElement("p");
      row.textContent = (item.employee || "Сотрудник") + " · " + sumText(item.amount);
      costs.append(row);
    });
  }
  const materials = object.materials || [];
  if (materials.length) {
    const title = document.createElement("h3");
    title.textContent = "Материалы";
    costs.append(title);
    materials.forEach(function (item) {
      const row = document.createElement("p");
      row.textContent = (item.title || "Позиция") + " · " + sumText(item.amount)
        + (item.supplier ? " · " + item.supplier : "");
      costs.append(row);
    });
  }
}

async function loadLeadPhotos() {
  if (!object.leadId || (object.photos && object.photos.length)) return;
  const response = await api("/api/leads/" + object.leadId + "/photos");
  if (!response.ok) return;
  const items = await response.json();
  if (!Array.isArray(items)) return;
  const box = document.querySelector("#panel-overview .photos");
  if (!box) return;
  box.replaceChildren();
  items.forEach(function (item) {
    const image = document.createElement("img");
    image.alt = "Фото из заявки";
    image.src = "/api/leads/" + object.leadId + "/photos/" + item.id;
    box.append(image);
  });
}

async function load() {
  if (!Number.isInteger(id) || id <= 0) {
    skeleton.hidden = true;
    banner.hidden = false;
    banner.textContent = "Не указан объект.";
    return;
  }
  const response = await api("/api/objects/" + id);
  skeleton.hidden = true;
  if (response.status === 401) {
    location.replace("login.html");
    return;
  }
  if (!response.ok) {
    banner.hidden = false;
    banner.textContent = "Объект не открылся.";
    return;
  }
  object = await response.json();
  card.hidden = false;
  render();
  await renderCrew();
  await renderPriceVersions(document.getElementById("panel-price"), id);
  await loadLeadPhotos();
  showTab(tab);
}

function numberOrNull(value) {
  const text = String(value || "").trim().replace(/\s/g, "").replace(",", ".");
  if (!text) return null;
  const number = Number(text);
  return Number.isFinite(number) ? number : null;
}

async function renderCrew() {
  const response = await api("/api/objects/" + id + "/crew");
  if (!response.ok) {
    document.getElementById("panel-expenses").textContent = "Траты не открылись.";
    return;
  }
  const crew = await response.json();
  renderExpenses(crew.expenses || []);
  renderPeople(crew.people || []);
  renderActs(crew.acts || []);
  renderTotals(crew);
}

function renderExpenses(rows) {
  const panel = document.getElementById("panel-expenses");
  panel.replaceChildren();
  const title = document.createElement("h2");
  title.textContent = "Траты";
  panel.append(title);
  const list = document.createElement("div");
  list.className = "notes";
  rows.forEach(function (row) {
    const line = document.createElement("p");
    line.className = "note-saved";
    line.textContent = (row.date || "—") + " · " + (row.title || "Трата") + " · " + sumText(row.amount);
    list.append(line);
  });
  panel.append(list);
  const form = document.createElement("form");
  form.className = "form-grid";
  const date = document.createElement("input");
  date.type = "date";
  const about = document.createElement("input");
  about.placeholder = "Трата";
  const amount = document.createElement("input");
  amount.inputMode = "decimal";
  amount.placeholder = "0";
  [["Дата", date], ["Трата", about], ["Сумма, ₽", amount]].forEach(function (pair) {
    const wrap = document.createElement("div");
    wrap.className = "field";
    const label = document.createElement("label");
    label.textContent = pair[0];
    wrap.append(label, pair[1]);
    form.append(wrap);
  });
  const add = document.createElement("button");
  add.className = "btn btn-primary";
  add.type = "submit";
  add.textContent = "Добавить трату";
  form.append(add);
  form.addEventListener("submit", async function (event) {
    event.preventDefault();
    if (!date.value || numberOrNull(amount.value) == null) {
      banner.hidden = false;
      banner.textContent = "У траты должны быть дата и сумма числом.";
      return;
    }
    const body = new FormData();
    body.append("date", date.value);
    body.append("amount", String(numberOrNull(amount.value)));
    body.append("kind", "object");
    body.append("category", "materials");
    body.append("object", object.address || "");
    body.append("supplier", about.value.trim());
    const saved = await api("/api/expenses", { method: "POST", body: body });
    if (!saved.ok) {
      banner.hidden = false;
      banner.textContent = "Трату записать не удалось.";
      return;
    }
    banner.hidden = true;
    await renderCrew();
    showTab("expenses");
  });
  panel.append(form);
}

function personField(labelText, control) {
  const wrap = document.createElement("label");
  wrap.className = "person-field";
  const caption = document.createElement("span");
  caption.textContent = labelText;
  wrap.append(caption, control);
  return wrap;
}

function renderPeople(rows) {
  const panel = document.getElementById("panel-people");
  panel.replaceChildren();
  const title = document.createElement("h2");
  title.textContent = "Сотрудники";
  const box = document.createElement("div");
  box.id = "people";
  function addRow(item) {
    const line = document.createElement("div");
    line.className = "person-card";
    const name = document.createElement("input");
    name.value = item && item.name ? item.name : "";
    name.setAttribute("aria-label", "Имя сотрудника");
    const work = document.createElement("input");
    work.value = item && item.work ? item.work : "";
    work.setAttribute("aria-label", "Вид работ");
    const advance = document.createElement("input");
    advance.inputMode = "decimal";
    advance.value = item && item.advance != null ? String(item.advance) : "";
    advance.setAttribute("aria-label", "Аванс");
    const finalPay = document.createElement("input");
    finalPay.inputMode = "decimal";
    finalPay.value = item && item.finalPay != null ? String(item.finalPay) : "";
    finalPay.setAttribute("aria-label", "Окончательный расчёт");
    const status = document.createElement("select");
    status.setAttribute("aria-label", "Статус расчёта");
    status.append(new Option("Не закрыт", "open"));
    status.append(new Option("Закрыт", "closed"));
    status.value = item && item.closed ? "closed" : "open";
    const remove = document.createElement("button");
    remove.type = "button";
    remove.className = "btn";
    remove.textContent = "Убрать";
    remove.addEventListener("click", function () { line.remove(); });
    line.append(
      personField("Имя", name),
      personField("Вид работ", work),
      personField("Аванс", advance),
      personField("Окончательный расчёт", finalPay),
      personField("Расчёт", status),
      remove
    );
    box.append(line);
  }
  rows.forEach(addRow);
  const add = document.createElement("button");
  add.type = "button";
  add.className = "btn";
  add.textContent = "Добавить сотрудника";
  add.addEventListener("click", function () { addRow(null); });
  const save = document.createElement("button");
  save.type = "button";
  save.className = "btn btn-primary";
  save.textContent = "Сохранить сотрудников";
  save.addEventListener("click", async function () {
    const people = [...box.querySelectorAll(".person-card")].map(function (line) {
      return {
        name: line.querySelector('[aria-label="Имя сотрудника"]').value.trim(),
        work: line.querySelector('[aria-label="Вид работ"]').value.trim(),
        advance: numberOrNull(line.querySelector('[aria-label="Аванс"]').value),
        finalPay: numberOrNull(line.querySelector('[aria-label="Окончательный расчёт"]').value),
        closed: line.querySelector('[aria-label="Статус расчёта"]').value === "closed"
      };
    });
    const response = await api("/api/objects/" + id + "/people", {
      method: "PUT",
      body: JSON.stringify({ people: people })
    });
    banner.hidden = false;
    banner.textContent = response.ok ? "Сотрудники сохранены." : "Сотрудников сохранить не удалось.";
    if (response.ok) {
      await renderCrew();
      showTab("people");
    }
  });
  panel.append(title, box, add, save);
}

function renderActs(rows) {
  const panel = document.getElementById("panel-acts");
  panel.replaceChildren();
  const title = document.createElement("h2");
  title.textContent = "Акты";
  const box = document.createElement("div");
  box.id = "acts";
  function addRow(item) {
    const line = document.createElement("div");
    line.className = "line act-row";
    const sum = document.createElement("input");
    sum.inputMode = "decimal";
    sum.placeholder = "Сумма акта";
    sum.value = item && item.sum != null ? String(item.sum) : "";
    sum.setAttribute("aria-label", "Сумма акта");
    const file = document.createElement("input");
    file.placeholder = "Файл акта";
    file.value = item && item.file ? item.file : "";
    file.setAttribute("aria-label", "Файл акта");
    const remove = document.createElement("button");
    remove.type = "button";
    remove.className = "btn";
    remove.textContent = "Убрать";
    remove.addEventListener("click", function () { line.remove(); });
    line.append(sum, file, remove);
    box.append(line);
  }
  rows.forEach(addRow);
  const add = document.createElement("button");
  add.type = "button";
  add.className = "btn";
  add.textContent = "Добавить акт";
  add.addEventListener("click", function () { addRow(null); });
  const note = document.createElement("p");
  note.className = "muted";
  note.textContent = "Сумму акта впишите сами.";
  const save = document.createElement("button");
  save.type = "button";
  save.className = "btn btn-primary";
  save.textContent = "Сохранить акты";
  save.addEventListener("click", async function () {
    const acts = [...box.querySelectorAll(".act-row")].map(function (line) {
      return {
        sum: numberOrNull(line.querySelector('[aria-label="Сумма акта"]').value),
        file: line.querySelector('[aria-label="Файл акта"]').value.trim()
      };
    });
    const response = await api("/api/objects/" + id + "/acts", {
      method: "PUT",
      body: JSON.stringify({ acts: acts })
    });
    banner.hidden = false;
    banner.textContent = response.ok ? "Акты сохранены." : "Акты сохранить не удалось.";
    if (response.ok) {
      await renderCrew();
      showTab("acts");
    }
  });
  panel.append(title, box, add, note, save);
}

function renderTotals(crew) {
  const panel = document.getElementById("panel-totals");
  panel.replaceChildren();
  const title = document.createElement("h2");
  title.textContent = "Итог";
  const note = document.createElement("p");
  note.className = "muted";
  note.textContent = crew.actsSum == null
    ? "Прибыль появится, когда будет сумма акта."
    : "Прибыль = сумма актов − себестоимость.";
  const list = document.createElement("dl");
  list.className = "totals";
  [["Себестоимость", crew.cost], ["Сумма актов", crew.actsSum], ["Прибыль", crew.profit]].forEach(function (pair) {
    const row = document.createElement("div");
    const dt = document.createElement("dt");
    dt.textContent = pair[0];
    const dd = document.createElement("dd");
    dd.textContent = sumText(pair[1]);
    row.append(dt, dd);
    list.append(row);
  });
  panel.append(title, note, list);
}

const access = await requireOwner();
if (access === "in") {
  bindLogout(document.getElementById("logout"));
  await load();
} else {
  skeleton.hidden = true;
  banner.hidden = false;
  banner.textContent = "Нет сети.";
}
