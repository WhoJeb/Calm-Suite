// The formula language (spec §8), in TypeScript.
//
// The server evaluates the same expressions in Python; both must give the
// same answer for every case in `shared/test-vectors/formula.json`, whose
// header is the full rulebook. This file follows that header step by step.
//
// How it works, in three stages, the classic way to build a small language:
//   1. tokenise: "1 + prop(\"A\")" -> [num 1] [op +] [ident prop] [( ] [str A] [)]
//   2. parse:    tokens -> a tree (AST) that encodes precedence: + under or, etc.
//   3. evaluate: walk the tree with the row's property values.
// Any error at any stage (bad syntax, wrong types, division by zero, unknown
// property) becomes `null`, which the UI renders as an em dash.
//
// Evaluation is deterministic: "now" and "today" are passed in, never read
// from the clock here, so tests (and the server) get the same answers.

// ---------------------------------------------------------------------------
// Values
// ---------------------------------------------------------------------------

/** A calendar date, optionally with a wall-clock time (no time zone: local). */
export class DateValue {
  constructor(
    readonly year: number,
    readonly month: number, // 1-12
    readonly day: number,
    readonly hour: number,
    readonly minute: number,
    readonly hasTime: boolean,
  ) {}

  /** Parse "YYYY-MM-DD" or "YYYY-MM-DDTHH:MM" (seconds, if any, are ignored). */
  static parse(s: string): DateValue | null {
    const m = /^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2})(?::\d{2}(?:\.\d+)?)?)?$/.exec(s);
    if (!m) return null;
    const hasTime = m[4] !== undefined;
    return new DateValue(+m[1], +m[2], +m[3], hasTime ? +m[4] : 0, hasTime ? +m[5] : 0, hasTime);
  }

  /** Minutes since 1970-01-01 00:00, treating the wall clock as if it were UTC. */
  toMinutes(): number {
    return Date.UTC(this.year, this.month - 1, this.day, this.hour, this.minute) / 60000;
  }

  static fromMinutes(total: number, hasTime: boolean): DateValue {
    const d = new Date(total * 60000);
    return new DateValue(
      d.getUTCFullYear(),
      d.getUTCMonth() + 1,
      d.getUTCDate(),
      hasTime ? d.getUTCHours() : 0,
      hasTime ? d.getUTCMinutes() : 0,
      hasTime,
    );
  }

  /** 0 = Monday … 6 = Sunday. */
  weekday(): number {
    return (new Date(Date.UTC(this.year, this.month - 1, this.day)).getUTCDay() + 6) % 7;
  }

  toString(): string {
    const date = `${pad(this.year, 4)}-${pad(this.month)}-${pad(this.day)}`;
    return this.hasTime ? `${date}T${pad(this.hour)}:${pad(this.minute)}` : date;
  }
}

function pad(n: number, width = 2): string {
  return String(n).padStart(width, "0");
}

/** A value while evaluating. `null` is the empty value. */
export type FormulaValue = number | string | boolean | DateValue | null;

/** A result as the test vectors (and the UI) see it. */
export type FormulaResult =
  | { type: "number"; value: number }
  | { type: "string"; value: string }
  | { type: "bool"; value: boolean }
  | { type: "date"; value: string };

/** An input value in the vectors' shape: {type, value} with value null for empty. */
export interface TypedValue {
  type: "number" | "string" | "bool" | "date";
  value: number | string | boolean | null;
}

export interface FormulaContext {
  /** Property NAME -> value. Names are case-sensitive. */
  props: Record<string, FormulaValue | TypedValue>;
  /** Local wall clock, "YYYY-MM-DDTHH:MM". */
  now: string;
  /** Local date, "YYYY-MM-DD". */
  today: string;
}

/** Thrown for every evaluation error; caught at the top and turned into null. */
class FormulaError extends Error {}

function fail(message: string): never {
  throw new FormulaError(message);
}

// ---------------------------------------------------------------------------
// 1. Tokeniser
// ---------------------------------------------------------------------------

type Token =
  | { kind: "num"; value: number }
  | { kind: "str"; value: string }
  | { kind: "ident"; value: string }
  | { kind: "op"; value: string }
  | { kind: "end" };

// Longest operators first, so ">=" is not read as ">" then "=".
const OPERATORS = ["==", "!=", ">=", "<=", ">", "<", "+", "-", "*", "/", "%", "(", ")", ","];

function tokenise(src: string): Token[] {
  const tokens: Token[] = [];
  let i = 0;
  while (i < src.length) {
    const ch = src[i];
    if (/\s/.test(ch)) {
      i++;
      continue;
    }
    // Numbers: 12 or 1.5 — no leading dot, no exponent.
    if (/[0-9]/.test(ch)) {
      const m = /^[0-9]+(\.[0-9]+)?/.exec(src.slice(i))!;
      tokens.push({ kind: "num", value: Number(m[0]) });
      i += m[0].length;
      continue;
    }
    // Strings: double quotes; the only escapes are \" and \\.
    if (ch === '"') {
      let value = "";
      i++;
      for (;;) {
        if (i >= src.length) fail("unterminated string");
        const c = src[i];
        if (c === '"') {
          i++;
          break;
        }
        if (c === "\\") {
          const next = src[i + 1];
          if (next !== '"' && next !== "\\") fail("bad escape");
          value += next;
          i += 2;
          continue;
        }
        value += c;
        i++;
      }
      tokens.push({ kind: "str", value });
      continue;
    }
    if (/[A-Za-z_]/.test(ch)) {
      const m = /^[A-Za-z_][A-Za-z0-9_]*/.exec(src.slice(i))!;
      tokens.push({ kind: "ident", value: m[0] });
      i += m[0].length;
      continue;
    }
    const op = OPERATORS.find((o) => src.startsWith(o, i));
    if (!op) fail(`unexpected character ${ch}`);
    tokens.push({ kind: "op", value: op });
    i += op.length;
  }
  tokens.push({ kind: "end" });
  return tokens;
}

// ---------------------------------------------------------------------------
// 2. Parser (recursive descent; one function per precedence level)
// ---------------------------------------------------------------------------

export type Node =
  | { kind: "lit"; value: FormulaValue }
  | { kind: "call"; name: string; args: Node[] }
  | { kind: "unary"; op: "-" | "not"; arg: Node }
  | { kind: "binary"; op: string; left: Node; right: Node };

class Parser {
  private pos = 0;
  constructor(private tokens: Token[]) {}

  private peek(): Token {
    return this.tokens[this.pos];
  }
  private isOp(value: string): boolean {
    const t = this.peek();
    return t.kind === "op" && t.value === value;
  }
  private isWord(value: string): boolean {
    const t = this.peek();
    return t.kind === "ident" && t.value === value;
  }
  private expectOp(value: string): void {
    if (!this.isOp(value)) fail(`expected ${value}`);
    this.pos++;
  }

  parseAll(): Node {
    const node = this.parseOr();
    if (this.peek().kind !== "end") fail("unexpected input after expression");
    return node;
  }

  // Loosest first: or < and < not < comparison < + - < * / % < unary minus < call/parens.
  private parseOr(): Node {
    let left = this.parseAnd();
    while (this.isWord("or")) {
      this.pos++;
      left = { kind: "binary", op: "or", left, right: this.parseAnd() };
    }
    return left;
  }
  private parseAnd(): Node {
    let left = this.parseNot();
    while (this.isWord("and")) {
      this.pos++;
      left = { kind: "binary", op: "and", left, right: this.parseNot() };
    }
    return left;
  }
  private parseNot(): Node {
    if (this.isWord("not")) {
      this.pos++;
      return { kind: "unary", op: "not", arg: this.parseNot() };
    }
    return this.parseComparison();
  }
  private parseComparison(): Node {
    let left = this.parseAdditive();
    for (;;) {
      const t = this.peek();
      if (t.kind === "op" && ["==", "!=", ">", ">=", "<", "<="].includes(t.value)) {
        this.pos++;
        left = { kind: "binary", op: t.value, left, right: this.parseAdditive() };
      } else return left;
    }
  }
  private parseAdditive(): Node {
    let left = this.parseMultiplicative();
    while (this.isOp("+") || this.isOp("-")) {
      const op = (this.tokens[this.pos++] as { value: string }).value;
      left = { kind: "binary", op, left, right: this.parseMultiplicative() };
    }
    return left;
  }
  private parseMultiplicative(): Node {
    let left = this.parseUnary();
    while (this.isOp("*") || this.isOp("/") || this.isOp("%")) {
      const op = (this.tokens[this.pos++] as { value: string }).value;
      left = { kind: "binary", op, left, right: this.parseUnary() };
    }
    return left;
  }
  private parseUnary(): Node {
    if (this.isOp("-")) {
      this.pos++;
      return { kind: "unary", op: "-", arg: this.parseUnary() };
    }
    return this.parsePrimary();
  }
  private parsePrimary(): Node {
    const t = this.peek();
    if (t.kind === "num" || t.kind === "str") {
      this.pos++;
      return { kind: "lit", value: t.value };
    }
    if (t.kind === "op" && t.value === "(") {
      this.pos++;
      const inner = this.parseOr();
      this.expectOp(")");
      return inner;
    }
    if (t.kind === "ident") {
      this.pos++;
      if (t.value === "true") return { kind: "lit", value: true };
      if (t.value === "false") return { kind: "lit", value: false };
      // Anything else must be a function call: name(args…)
      this.expectOp("(");
      const args: Node[] = [];
      if (!this.isOp(")")) {
        args.push(this.parseOr());
        while (this.isOp(",")) {
          this.pos++;
          args.push(this.parseOr());
        }
      }
      this.expectOp(")");
      return { kind: "call", name: t.value, args };
    }
    // Say what was found, so "1 +" reads "the formula ends too soon".
    fail(t.kind === "end" ? "the formula ends too soon" : t.kind === "op" ? `unexpected "${t.value}"` : "unexpected token");
  }
}

/** Parse an expression into a tree; throws on syntax errors. */
export function parseFormula(src: string): Node {
  return new Parser(tokenise(src)).parseAll();
}

// ---------------------------------------------------------------------------
// 3. Evaluator
// ---------------------------------------------------------------------------

function toValue(v: FormulaValue | TypedValue | undefined): FormulaValue {
  if (v === undefined || v === null) return null;
  if (typeof v === "object" && !(v instanceof DateValue)) {
    // {type, value} as in the vectors
    if (v.value === null) return null;
    if (v.type === "date") return DateValue.parse(String(v.value)) ?? fail("bad date");
    return v.value;
  }
  return v;
}

/** Text conversion used by `+` with a string and by concat(). */
export function formulaToText(v: FormulaValue): string {
  if (v === null) return "";
  if (typeof v === "boolean") return v ? "true" : "false";
  if (v instanceof DateValue) return v.toString();
  if (typeof v === "number") {
    if (Number.isInteger(v) && Math.abs(v) < 1e15) return String(v === 0 ? 0 : v); // no "-0"
    return String(v);
  }
  return v;
}

function num(v: FormulaValue): number {
  if (typeof v !== "number") fail("expected a number");
  return v;
}
function bool(v: FormulaValue): boolean {
  if (typeof v !== "boolean") fail("expected true or false");
  return v;
}
function str(v: FormulaValue): string {
  if (typeof v !== "string") fail("expected text");
  return v;
}
function date(v: FormulaValue): DateValue {
  if (!(v instanceof DateValue)) fail("expected a date");
  return v;
}
function wholeNumber(v: FormulaValue): number {
  const n = num(v);
  if (!Number.isInteger(n)) fail("expected a whole number");
  return n;
}

/** Compare strings by Unicode code point (JS `<` compares UTF-16 units). */
export function compareText(a: string, b: string): number {
  const ia = a[Symbol.iterator]();
  const ib = b[Symbol.iterator]();
  for (;;) {
    const x = ia.next();
    const y = ib.next();
    if (x.done && y.done) return 0;
    if (x.done) return -1;
    if (y.done) return 1;
    const cx = x.value.codePointAt(0)!;
    const cy = y.value.codePointAt(0)!;
    if (cx !== cy) return cx < cy ? -1 : 1;
  }
}

/** == semantics: never errors; same type and same value; null == null. */
export function formulaEquals(a: FormulaValue, b: FormulaValue): boolean {
  if (a === null || b === null) return a === b;
  if (a instanceof DateValue || b instanceof DateValue) {
    return a instanceof DateValue && b instanceof DateValue && a.toMinutes() === b.toMinutes();
  }
  return typeof a === typeof b && a === b;
}

/** Ordering for > >= < <=: two numbers, two strings or two dates; else error. */
function order(a: FormulaValue, b: FormulaValue): number {
  if (typeof a === "number" && typeof b === "number") return a - b;
  if (typeof a === "string" && typeof b === "string") return compareText(a, b);
  if (a instanceof DateValue && b instanceof DateValue) return a.toMinutes() - b.toMinutes();
  fail("cannot order these values");
}

const UNIT_MINUTES: Record<string, number> = { hours: 60, days: 1440, weeks: 10080 };

function daysInMonth(year: number, month: number): number {
  return new Date(Date.UTC(year, month, 0)).getUTCDate();
}

function dateAdd(d: DateValue, n: number, unit: string): DateValue {
  if (unit === "days" || unit === "weeks") {
    const minutes = n * UNIT_MINUTES[unit];
    return DateValue.fromMinutes(d.toMinutes() + minutes, d.hasTime);
  }
  if (unit === "hours") {
    // Adding hours to a date-only value turns it into a date-time from 00:00.
    return DateValue.fromMinutes(d.toMinutes() + n * 60, true);
  }
  if (unit === "months" || unit === "years") {
    const months = unit === "months" ? n : n * 12;
    const index = d.year * 12 + (d.month - 1) + months;
    const year = Math.floor(index / 12);
    const month = (index % 12) + 1;
    // Keep the day of month, clamped: Jan 31 + 1 month = Feb 28.
    const day = Math.min(d.day, daysInMonth(year, month));
    return new DateValue(year, month, day, d.hour, d.minute, d.hasTime);
  }
  fail("unknown unit");
}

function dateBetween(a: DateValue, b: DateValue, unit: string): number {
  if (unit in UNIT_MINUTES) return Math.trunc((a.toMinutes() - b.toMinutes()) / UNIT_MINUTES[unit]);
  if (unit === "months" || unit === "years") {
    let m = a.year * 12 + a.month - (b.year * 12 + b.month);
    // A month only counts once the day (and time) of month is reached.
    const restA = [a.day, a.hour, a.minute];
    const restB = [b.day, b.hour, b.minute];
    const cmp = compareTuples(restA, restB);
    if (m > 0 && cmp < 0) m -= 1;
    if (m < 0 && cmp > 0) m += 1;
    return unit === "months" ? m : Math.trunc(m / 12);
  }
  fail("unknown unit");
}

function compareTuples(a: number[], b: number[]): number {
  for (let i = 0; i < a.length; i++) if (a[i] !== b[i]) return a[i] - b[i];
  return 0;
}

const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
const WEEKDAYS = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];

function formatDate(d: DateValue, pattern: string): string {
  let out = "";
  let i = 0;
  // Try tokens in this exact order at each position; anything else is literal.
  const tokens: [string, () => string][] = [
    ["YYYY", () => pad(d.year, 4)],
    ["MMM", () => MONTHS[d.month - 1]],
    ["ddd", () => WEEKDAYS[d.weekday()]],
    ["MM", () => pad(d.month)],
    ["DD", () => pad(d.day)],
    ["HH", () => pad(d.hour)],
    ["mm", () => pad(d.minute)],
  ];
  outer: while (i < pattern.length) {
    for (const [token, render] of tokens) {
      if (pattern.startsWith(token, i)) {
        out += render();
        i += token.length;
        continue outer;
      }
    }
    out += pattern[i++];
  }
  return out;
}

function roundTo(n: number, places: number): number {
  const s = Math.sign(n);
  const a = Math.abs(n);
  if (places >= 0) return (s * Math.floor(a * 10 ** places + 0.5)) / 10 ** places;
  return s * Math.floor(a / 10 ** -places + 0.5) * 10 ** -places;
}

class Evaluator {
  constructor(private ctx: FormulaContext) {}

  eval(node: Node): FormulaValue {
    switch (node.kind) {
      case "lit":
        return node.value;
      case "unary": {
        const v = this.eval(node.arg);
        return node.op === "-" ? -num(v) : !bool(v);
      }
      case "binary":
        return this.binary(node.op, node.left, node.right);
      case "call":
        return this.call(node.name, node.args);
    }
  }

  private binary(op: string, leftNode: Node, rightNode: Node): FormulaValue {
    // and / or short-circuit: the right side is only evaluated when needed.
    if (op === "and") return bool(this.eval(leftNode)) ? bool(this.eval(rightNode)) : false;
    if (op === "or") return bool(this.eval(leftNode)) ? true : bool(this.eval(rightNode));

    const a = this.eval(leftNode);
    const b = this.eval(rightNode);
    switch (op) {
      case "+":
        if (typeof a === "string" || typeof b === "string") return formulaToText(a) + formulaToText(b);
        return num(a) + num(b);
      case "-":
        return num(a) - num(b);
      case "*":
        return num(a) * num(b);
      case "/":
        if (num(b) === 0) fail("division by zero");
        return num(a) / num(b);
      case "%":
        if (num(b) === 0) fail("division by zero");
        return num(a) % num(b); // JS % keeps the sign of the left side, as the spec wants
      case "==":
        return formulaEquals(a, b);
      case "!=":
        return !formulaEquals(a, b);
      case ">":
        return order(a, b) > 0;
      case ">=":
        return order(a, b) >= 0;
      case "<":
        return order(a, b) < 0;
      case "<=":
        return order(a, b) <= 0;
    }
    fail(`unknown operator ${op}`);
  }

  private call(name: string, argNodes: Node[]): FormulaValue {
    // if() is special: only the chosen branch is evaluated.
    if (name === "if") {
      if (argNodes.length !== 3) fail("if needs 3 arguments");
      return bool(this.eval(argNodes[0])) ? this.eval(argNodes[1]) : this.eval(argNodes[2]);
    }
    const args = argNodes.map((n) => this.eval(n));
    const arity = (n: number) => {
      if (args.length !== n) fail(`${name} needs ${n} arguments`);
    };
    switch (name) {
      case "prop": {
        arity(1);
        const key = str(args[0]);
        if (!Object.prototype.hasOwnProperty.call(this.ctx.props, key)) fail(`unknown property "${key}"`);
        return toValue(this.ctx.props[key]);
      }
      case "concat":
        return args.map(formulaToText).join("");
      case "length":
        arity(1);
        return [...str(args[0])].length; // code points, so an emoji counts once
      case "round": {
        if (args.length !== 1 && args.length !== 2) fail("round needs 1 or 2 arguments");
        const places = args.length === 2 ? wholeNumber(args[1]) : 0;
        return roundTo(num(args[0]), places);
      }
      case "floor":
        arity(1);
        return Math.floor(num(args[0]));
      case "ceil":
        arity(1);
        return Math.ceil(num(args[0]));
      case "abs":
        arity(1);
        return Math.abs(num(args[0]));
      case "min":
      case "max": {
        if (args.length === 0) fail(`${name} needs at least one number`);
        const nums = args.map(num);
        return name === "min" ? Math.min(...nums) : Math.max(...nums);
      }
      case "now":
        arity(0);
        return DateValue.parse(this.ctx.now) ?? fail("bad now");
      case "today":
        arity(0);
        return DateValue.parse(this.ctx.today) ?? fail("bad today");
      case "empty":
        arity(1);
        return args[0] === null || args[0] === "";
      case "dateAdd":
        arity(3);
        return dateAdd(date(args[0]), wholeNumber(args[1]), str(args[2]));
      case "dateBetween":
        arity(3);
        return dateBetween(date(args[0]), date(args[1]), str(args[2]));
      case "formatDate":
        arity(2);
        return formatDate(date(args[0]), str(args[1]));
    }
    fail(`unknown function ${name}`);
  }
}

/** Evaluate to a raw value; null on any error. */
export function evaluateFormulaValue(expression: string, ctx: FormulaContext): FormulaValue {
  try {
    const v = new Evaluator(ctx).eval(parseFormula(expression));
    if (typeof v === "number" && !Number.isFinite(v)) return null; // NaN / ±Infinity
    return v;
  } catch (e) {
    if (e instanceof FormulaError || e instanceof RangeError) return null;
    throw e; // a real bug in this file: let it surface
  }
}

/**
 * Like evaluateFormulaValue, but says WHY it failed — for the formula editor's
 * live preview ("unknown function foo", "unknown property \"Due\""). Rows still
 * show an error as "—" (spec §8); only the editor shows the message.
 */
export function checkFormula(expression: string, ctx: FormulaContext): { value: FormulaValue; error: string | null } {
  try {
    const v = new Evaluator(ctx).eval(parseFormula(expression));
    if (typeof v === "number" && !Number.isFinite(v)) return { value: null, error: "the result is not a finite number (division by zero?)" };
    return { value: v, error: null };
  } catch (e) {
    if (e instanceof FormulaError) return { value: null, error: e.message };
    if (e instanceof RangeError) return { value: null, error: "a formula refers to itself" };
    throw e;
  }
}

/** Evaluate to the vectors' {type, value} shape; null for errors or an empty result. */
export function evaluateFormula(expression: string, ctx: FormulaContext): FormulaResult | null {
  return toResult(evaluateFormulaValue(expression, ctx));
}

export function toResult(v: FormulaValue): FormulaResult | null {
  if (v === null) return null;
  if (typeof v === "number") return { type: "number", value: v === 0 ? 0 : v };
  if (typeof v === "string") return { type: "string", value: v };
  if (typeof v === "boolean") return { type: "bool", value: v };
  return { type: "date", value: v.toString() };
}

/** How the UI shows a formula result: errors and empty as an em dash. */
export function formatFormulaResult(r: FormulaResult | null): string {
  if (r === null) return "—";
  if (r.type === "number") return formulaToText(r.value);
  return String(r.value);
}
