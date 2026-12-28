// window._emscriptenModule = Module;
// window.ccall = Module.ccall;
// window.cwrap = Module.cwrap;

function initWasmFunctions() {
  window.Module = Module;
  window.wasm = {
    getValue: Module.getValue, // address, type

    Undo: Module.cwrap("Undo", "void", []),
    Redo: Module.cwrap("Redo", "void", []),
    PushFingerHistory: Module.cwrap("PushFingerHistory", "void", []),

    AddModel: Module.cwrap("AddModel", "void", ["string"]),
    AddProp: Module.cwrap("AddProp", "void", ["string"]),
    Remove: Module.cwrap("Remove", "void", []),
    ChangeModel: Module.cwrap("ChangeModel", "void", ["string"]),
    ResetPose: Module.cwrap("ResetPose", "void", []),

    Duplicate: Module.cwrap("Duplicate", "void", []),

    SetGridLines: Module.cwrap("SetGridLines", "void", ["number"]),
    GetGridLines: Module.cwrap("GetGridLines", "number", []),
    SetSky: Module.cwrap("SetSky", "void", ["number"]),
    GetSky: Module.cwrap("GetSky", "number", []),
    SetUnderwear: Module.cwrap("SetUnderwear", "void", ["number"]),
    GetUnderwear: Module.cwrap("GetUnderwear", "number", []),
    SetPreviewMode: Module.cwrap("SetPreviewMode", "void", ["number"]),
    GetPreviewMode: Module.cwrap("GetPreviewMode", "number", []),

    Lock: Module.cwrap("Lock", "void", ["number"]),
    GetLocked: Module.cwrap("GetLocked", "number", []),

    SetScale: Module.cwrap("SetScale", "void", ["number"]),
    GetScale: Module.cwrap("GetScale", "number", []),

    SetPropScale: Module.cwrap("SetPropScale", "void", [
      "number",
      "number",
      "number",
    ]),
    GetPropScale: Module.cwrap(
      "GetPropScale",
      "number", // address to array of 3 float
      []
    ),

    SetManipulatorMode: Module.cwrap("SetManipulatorMode", "void", ["number"]),
    GetManipulatorMode: Module.cwrap("GetManipulatorMode", "number", []),

    SetObjectPos: Module.cwrap("SetObjectPos", "void", [
      "number",
      "number",
      "number",
    ]),
    GetObjectPos: Module.cwrap(
      "GetObjectPos",
      "number", // address to array of 3 float
      []
    ),

    GetRotAxes: Module.cwrap("GetRotAxes", "void", [
      "number",
      "number",
      "number",
    ]),
    RotateAlongAxis: Module.cwrap(
      "RotateAlongAxis",
      "void",
      ["number", "number"] // axisIdx, dt
    ),

    ToggleHandMode: Module.cwrap("ToggleHandMode", "void", ["number"]),
    GetFingerMode: Module.cwrap("GetFingerMode", "number", []),
    GetFingerAmountCurl: Module.cwrap("GetFingerAmountCurl", "void", [
      "number",
      "number",
    ]),
    MoveFinger: Module.cwrap("MoveFinger", "void", ["number", "number"]),
    ApplyLeftHandPose: Module.cwrap("ApplyLeftHandPose", "void", ["number"]),
    ApplyRightHandPose: Module.cwrap("ApplyRightHandPose", "void", ["number"]),
    ApplyBodyPose: Module.cwrap("ApplyBodyPose", "void", ["number"]),

    SetPerspective: Module.cwrap("SetPerspective", "void", ["number"]),
    GetPerspective: Module.cwrap("GetPerspective", "number", []),
    FrameSelected: Module.cwrap("FrameSelected", "void", []),
    SetView: Module.cwrap("SetView", "void", ["number"]),
    SetBrightness: Module.cwrap("SetBrightness", "void", ["number"]),
    GetBrightness: Module.cwrap("GetBrightness", "number", []),
    SetGIStrength: Module.cwrap("SetGIStrength", "void", ["number"]),
    GetGIStrength: Module.cwrap("GetGIStrength", "number", []),

    SetMaterialColor: Module.cwrap("SetMaterialColor", "void", [
      "number",
      "number",
      "number",
    ]),
    GetMaterialColor: Module.cwrap(
      "GetMaterialColor",
      "number", // address to array of 3 float
      []
    ),
    SetHairMaterialColor: Module.cwrap("SetHairMaterialColor", "void", [
      "number",
      "number",
      "number",
    ]),
    GetHairMaterialColor: Module.cwrap(
      "GetHairMaterialColor",
      "number", // address to array of 3 float
      []
    ),

    AddHair: Module.cwrap("AddHair", "void", ["string"]),
    RemoveHair: Module.cwrap("RemoveHair", "void", []),

    GetSelectedPart: Module.cwrap("GetSelectedPart", "number", []),

    GetControlDOF: Module.cwrap("GetControlDOF", "number", []),

    Resize: Module.cwrap("Resize", "void", ["number", "number"]),
  };

  if (typeof Module._SetBodyMorph === "function" && typeof Module._GetBodyMorph === "function") {
    window.wasm.SetBodyMorph = Module.cwrap("SetBodyMorph", "void", ["number", "number"]);
    window.wasm.GetBodyMorph = Module.cwrap("GetBodyMorph", "number", ["number"]);
  }

  let bodyPartMorphValues = Array(9).fill(0);
  let bodyMorphProfile = 0;
  let bodyMorphTargetProfile = 0;
  let bodyMorphTargetSignature = null;
  let bodyMorphLockRequested = false;
  let bodyMorphActiveProgram = null;
  const bodyMorphLocations = new WeakMap();
  const contourPrograms = new WeakMap();
  const morphScaleCache = new WeakMap();
  const morphBoneCache = new WeakMap();
  // Vertex buffer byte lengths from the six bundled character meshes.
  const profileBySize = new Map([
    [822172, 0], [971308, 1], [985816, 2], [1097616, 3], [1929148, 4], [967772, 5],
  ]);
  const meshProfiles = new WeakMap();
  function nowFrameTime() {
    return (document.timeline && document.timeline.currentTime != null)
      ? document.timeline.currentTime
      : (typeof performance !== "undefined" ? Math.floor(performance.now() / 16) : 0);
  }
  function meshProfile(gl, program) {
    const position = gl.getAttribLocation(program, "inPosition");
    if (position < 0) return null;
    const buffer = gl.getVertexAttrib(position, gl.VERTEX_ATTRIB_ARRAY_BUFFER_BINDING);
    if (!buffer) return null;
    if (!meshProfiles.has(buffer)) {
      const previous = gl.getParameter(gl.ARRAY_BUFFER_BINDING);
      gl.bindBuffer(gl.ARRAY_BUFFER, buffer);
      const size = gl.getBufferParameter(gl.ARRAY_BUFFER, gl.BUFFER_SIZE);
      gl.bindBuffer(gl.ARRAY_BUFFER, previous);
      meshProfiles.set(buffer, profileBySize.get(size) ?? null);
    }
    return meshProfiles.get(buffer);
  }
  // AddModel always inserts at the origin. Keep a snapshot of the last
  // rendered characters so the next addition can clear their arm spans.
  const characterRoots = new Map();
  let sceneFrame;
  function recordCharacter(gl, program, signature) {
    const frame = nowFrameTime();
    if (frame !== sceneFrame) {
      characterRoots.clear();
      sceneFrame = frame;
    }
    if (!signature) return;
    const key = signature.join(",");
    if (characterRoots.has(key) || meshProfile(gl, program) === null) return;
    const locs = bodyMorphLocations.get(program);
    let scale;
    if (typeof GL !== "undefined" && GL.programInfos && GL.uniforms) {
      const uniforms = GL.programInfos[program.name]?.uniforms;
      const wsLoc = uniforms?.worldScale && GL.uniforms[uniforms.worldScale[1]];
      if (wsLoc && morphScaleCache.has(wsLoc)) {
        scale = morphScaleCache.get(wsLoc);
      }
    }
    if (scale === undefined) {
      scale = (locs && locs.scale && morphScaleCache.has(locs.scale))
        ? morphScaleCache.get(locs.scale)
        : ((locs && locs.scale) ? (gl.getUniform(program, locs.scale) || 1) : 1);
      if (locs && locs.scale && !morphScaleCache.has(locs.scale)) {
        morphScaleCache.set(locs.scale, scale);
      }
    }
    // Transform the mid-body point (0, 10, 0) by the root dual quaternion.
    const [w, x, y, z, dw, dx, dy, dz] = signature;
    characterRoots.set(key, {
      x: 2 * (w * dx - dw * x + y * dz - z * dy) + 20 * scale * (x * y - w * z),
      z: 2 * (w * dz - dw * z + x * dy - y * dx) + 20 * scale * (y * z + w * x),
      scale,
    });
  }
  window.freeCharacterX = function () {
    const bodies = Array.from(characterRoots.values()).filter((body) => Math.abs(body.z) < 2 * (1 + body.scale));
    let x = 0;
    for (const body of bodies.sort((a, b) => a.x - b.x)) {
      const clearance = 8.6 * (1 + body.scale);
      if (Math.abs(body.x - x) < clearance) x = body.x + clearance;
    }
    return x;
  };

  // The renderer draws an outline for the selected character. Associate that
  // draw with the scene ID, since several instances can share a mesh profile.
  const characters = new Map();
  let activeId = null;
  window.bindMorphCharacter = id => {
    activeId = id || null;
  };
  window.removeMorphCharacter = () => {
    characters.delete(activeId);
    activeId = null;
    bodyMorphTargetSignature = null;
    bodyMorphLockRequested = false;
    window.bodyMorphTargetStatus = "unlocked";
  };
  const sameRoot = (a, b) => b && a.every((v, i) => Math.abs(v - b[i]) < 0.0001);
  let selectedIsTarget = false;
  window.isSelectedMorphTarget = () => selectedIsTarget || bodyMorphLockRequested;
  const applyBodyMorphForDraw = (gl, program) => {
    const signature = bodyMorphRootSignature(gl, program, bodyMorphLocations, morphBoneCache);
    recordCharacter(gl, program, signature);
    if (!signature) return;
    const profile = meshProfile(gl, program);
    const outlined = profile !== null && isBodyMorphContourProgram(gl, program, contourPrograms);
    if (bodyMorphLockRequested && outlined) {
      bodyMorphTargetProfile = profile;
      bodyMorphTargetSignature = signature;
      if (activeId) characters.set(activeId, { profile, signature, values: bodyPartMorphValues });
      bodyMorphLockRequested = false;
      window.bodyMorphTargetStatus = "locked";
      window.dispatchEvent(new CustomEvent("poser-morph-locked", { detail: profile }));
    }
    const current = profile === bodyMorphTargetProfile && sameRoot(signature, bodyMorphTargetSignature);
    let values = current ? bodyPartMorphValues : null;
    if (!current && profile !== null) {
      for (const [id, character] of characters) {
        if (profile !== character.profile || !sameRoot(signature, character.signature)) continue;
        values = character.values;
        if (outlined && id !== activeId) {
          activeId = id;
          bodyMorphTargetSignature = signature;
          bodyMorphTargetProfile = profile;
          bodyPartMorphValues = values;
          window.dispatchEvent(new CustomEvent("poser-character-selected", { detail: { id, profile } }));
        }
        break;
      }
    }
    if (outlined) selectedIsTarget = Boolean(values);
    const enabled = Boolean(values && values.some(Boolean));
    applyBodyMorphUniform(gl, program, values || bodyPartMorphValues, profile ?? 0, enabled, bodyMorphLocations);
    return profile === null ? null : { profile, enabled };
  };
  window.bodyMorphTargetStatus = "unlocked";
  window.getBodyPartMorphValues = function () {
    return bodyPartMorphValues.slice();
  };
  window.setBodyPartMorphValues = function (values) {
    bodyPartMorphValues = Array.from({ length: 9 }, (_, index) => Math.max(-1, Math.min(1, Number(values[index]) || 0)));
    const character = characters.get(activeId);
    if (character) character.values = bodyPartMorphValues;
  };
  window.setBodyMorphProfile = function (profile) {
    bodyMorphProfile = Math.max(0, Math.min(5, Math.round(Number(profile) || 0)));
    if (bodyMorphLockRequested) bodyMorphTargetProfile = bodyMorphProfile;
  };
  window.lockBodyMorphToSelected = function (profile = bodyMorphProfile) {
    bodyMorphTargetProfile = Math.max(0, Math.min(5, Math.round(Number(profile) || 0)));
    bodyMorphTargetSignature = null;
    bodyMorphLockRequested = true;
    window.bodyMorphTargetStatus = "waiting";
  };
  window.getBodyMorphTargetStatus = function () {
    return window.bodyMorphTargetStatus;
  };
  window.initBodyMorphShaderBridge = function () {
    const gl = Module.ctx;
    if (!gl) return false;
    if (gl.__bodyMorphBridgeInstalled) return true;
    const bindContacts = createMorphContacts(gl, morphBoneCache, morphScaleCache);

    bodyMorphActiveProgram = gl.getParameter(gl.CURRENT_PROGRAM) || null;
    const originalUseProgram = gl.useProgram.bind(gl);
    gl.useProgram = function (program) {
      bodyMorphActiveProgram = program || null;
      originalUseProgram(program);
    };
    for (const method of ["drawArrays", "drawElements", "drawArraysInstanced", "drawElementsInstanced"]) {
      if (typeof gl[method] !== "function") continue;
      const originalDraw = gl[method].bind(gl);
      gl[method] = function (...args) {
        const program = bodyMorphActiveProgram;
        const body = program && applyBodyMorphForDraw(gl, program);
        const contacts = body && bindContacts(program, bodyMorphLocations.get(program), body.enabled, body.profile);
        try {
          return originalDraw(...args);
        } finally {
          if (contacts) {
            gl.disableVertexAttribArray(5);
            gl.disableVertexAttribArray(6);
            if (body.enabled) gl.disableVertexAttribArray(7);
          }
        }
      };
    }
    gl.__bodyMorphBridgeInstalled = true;
    return true;
  };

  var canvas = document.getElementById("canvas");
  // canvas.onresize = function() {
  window.onresize = function () {
    const w = Math.max(1, Math.floor(window.innerWidth));
    const h = Math.max(1, Math.floor(window.innerHeight));
    if (canvas.width !== w || canvas.height !== h) {
      canvas.width = w;
      canvas.height = h;
      if (window.wasmReady && window.wasm && typeof window.wasm.Resize === "function") {
        window.wasm.Resize(w, h);
      }
    }
  };
  window.initBodyMorphShaderBridge();
}

// Match the skinned shaders' WXYZ dual quaternions. The bundled body
// buffers contain position, four byte bone IDs, weights, normal and UV.
function skinMorphVertices(mesh, rotations, duals, scale) {
  const { bytes, rest, posed } = mesh;
  for (let i = 0, v = 0; i < posed.length; i += 3, v += 13) {
    const ids = v * 4 + 12;
    const root = bytes[ids] * 4;
    let w = 0, x = 0, y = 0, z = 0, dw = 0, dx = 0, dy = 0, dz = 0;
    for (let k = 0; k < 4; k++) {
      let weight = rest[v + 4 + k];
      if (!weight) continue;
      const b = bytes[ids + k] * 4;
      if (k && rotations[root] * rotations[b] + rotations[root + 1] * rotations[b + 1]
          + rotations[root + 2] * rotations[b + 2] + rotations[root + 3] * rotations[b + 3] < 0) {
        weight = -weight;
      }
      w += weight * rotations[b];
      x += weight * rotations[b + 1];
      y += weight * rotations[b + 2];
      z += weight * rotations[b + 3];
      dw += weight * duals[b];
      dx += weight * duals[b + 1];
      dy += weight * duals[b + 2];
      dz += weight * duals[b + 3];
    }
    const a = rest[v], b = rest[v + 1], c = rest[v + 2];
    const u = y * c - z * b + w * a;
    const t = z * a - x * c + w * b;
    const s = x * b - y * a + w * c;
    const factor = 2 / Math.max(1e-8, w * w + x * x + y * y + z * z);
    const nx = rest[v + 8], ny = rest[v + 9], nz = rest[v + 10];
    const rx = y * nz - z * ny + w * nx;
    const ry = z * nx - x * nz + w * ny;
    const rz = x * ny - y * nx + w * nz;
    mesh.normals[i] = nx + factor * (y * rz - z * ry);
    mesh.normals[i + 1] = ny + factor * (z * rx - x * rz);
    mesh.normals[i + 2] = nz + factor * (x * ry - y * rx);
    posed[i] = a + factor * (y * s - z * t + (w * dx - dw * x + y * dz - z * dy) / scale);
    posed[i + 1] = b + factor * (z * u - x * s + (w * dy - dw * y + z * dx - x * dz) / scale);
    posed[i + 2] = c + factor * (x * t - y * u + (w * dz - dw * z + x * dy - y * dx) / scale);
  }
}

// Include a 0.7-unit rim for creases just outside the sampled triangles
// plus one unit for the shader's smooth transition to full movement.
const morphReach = 1.7;
const morphCellWidth = morphReach / 2;

function morphCell(x, y, z) {
  return (x + 101 * y + 10007 * z) & 65535;
}

// Strict segment/triangle test. Coplanar faces and shared edges are
// not penetrations. Use the same coordinates on both sides of UV seams.
function crossesFace(p, i, j, a, b, c) {
  if (i === a || i === b || i === c || j === a || j === b || j === c) return false;
  const x = p[a], y = p[a + 1], z = p[a + 2];
  const ux = p[b] - x, uy = p[b + 1] - y, uz = p[b + 2] - z;
  const vx = p[c] - x, vy = p[c + 1] - y, vz = p[c + 2] - z;
  const dx = p[j] - p[i], dy = p[j + 1] - p[i + 1], dz = p[j + 2] - p[i + 2];
  const hx = dy * vz - dz * vy, hy = dz * vx - dx * vz, hz = dx * vy - dy * vx;
  const det = ux * hx + uy * hy + uz * hz;
  if (Math.abs(det) < 1e-10) return false;
  const sx = p[i] - x, sy = p[i + 1] - y, sz = p[i + 2] - z;
  const r = (sx * hx + sy * hy + sz * hz) / det;
  if (r <= 1e-5 || r >= 0.99999) return false;
  const qx = sy * uz - sz * uy, qy = sz * ux - sx * uz, qz = sx * uy - sy * ux;
  const s = (dx * qx + dy * qy + dz * qz) / det;
  if (s <= 1e-5 || r + s >= 0.99999) return false;
  const t = (vx * qx + vy * qy + vz * qz) / det;
  return t > 1e-5 && t < 0.99999;
}

function markPoseCrossings(mesh, p, retry = false, trial = null, hinges = null) {
  const { indices, weld, editable, bounds, hits, cells } = mesh;
  // A joint search shares the stationary triangles across all angles.
  const reuse = trial?.fixed !== undefined;
  if (!reuse) {
    for (const bucket of cells.values()) bucket.length = 0;
  } else {
    for (const bucket of trial.touched) bucket.length = bucket.base;
  }
  hits.fill(0);
  // Insert fixed faces first. On subsequent passes only faces in the
  // affected neighborhood can have changed their intersections.
  const { order, affected } = mesh;
  const moving = trial?.weights ?? (retry ? affected : editable);
  let count = 0, fixed = trial?.fixed ?? 0, end = order.length;
  if (!reuse) {
    for (let k = 0; k < indices.length; k += 3) {
      if (moving[weld[indices[k]]] || moving[weld[indices[k + 1]]] || moving[weld[indices[k + 2]]]) {
        order[--end] = k;
      } else order[fixed++] = k;
    }
  }
  if (trial && !reuse) {
    trial.fixed = fixed;
    trial.touched = [];
    trial.id = Symbol();
    // Test the joint before the rigid segment. No need to
    // compare two triangles which undergo the same rigid transform.
    for (let n = fixed; n < order.length; n++) {
      const k = order[n];
      if (moving[weld[indices[k]]] * moving[weld[indices[k + 1]]] * moving[weld[indices[k + 2]]] !== 1) {
        order[n] = order[end];
        order[end++] = k;
      }
    }
    trial.rigidStart = end;
  }
  for (let n = reuse ? fixed : 0; n < order.length; n++) {
    const k = order[n];
    const a = weld[indices[k]] * 3, b = weld[indices[k + 1]] * 3, c = weld[indices[k + 2]] * 3;
    const rigid = trial && n >= trial.rigidStart;
    for (let d = 0; d < 3; d++) {
      bounds[2 * k + d] = Math.min(p[a + d], p[b + d], p[c + d]);
      bounds[2 * k + d + 3] = Math.max(p[a + d], p[b + d], p[c + d]);
    }
    const l = 2 * k;
    for (let x = Math.floor(bounds[l] * 3); x <= bounds[l + 3] * 3; x++) {
      for (let y = Math.floor(bounds[l + 1] * 3); y <= bounds[l + 4] * 3; y++) {
        for (let z = Math.floor(bounds[l + 2] * 3); z <= bounds[l + 5] * 3; z++) {
          const key = morphCell(x, y, z);
          let bucket = cells.get(key);
          if (!bucket) cells.set(key, bucket = []);
          if (n < fixed) {
            bucket.push(k);
            continue;
          }
          if (trial && !rigid && bucket.stamp !== trial.id) {
            bucket.stamp = trial.id;
            bucket.base = bucket.length;
            trial.touched.push(bucket);
          }
          for (const j of bucket) {
            const m = 2 * j;
            if (bounds[l] >= bounds[m + 3] || bounds[l + 3] <= bounds[m]
              || bounds[l + 1] >= bounds[m + 4] || bounds[l + 4] <= bounds[m + 1]
              || bounds[l + 2] >= bounds[m + 5] || bounds[l + 5] <= bounds[m + 2]) continue;
            const u = weld[indices[j]] * 3, v = weld[indices[j + 1]] * 3, w = weld[indices[j + 2]] * 3;
            // Count each pair only in its first shared cell.
            if (x !== Math.floor(Math.max(bounds[l], bounds[m]) * 3)
              || y !== Math.floor(Math.max(bounds[l + 1], bounds[m + 1]) * 3)
              || z !== Math.floor(Math.max(bounds[l + 2], bounds[m + 2]) * 3)) continue;
            if (crossesFace(p, a, b, u, v, w) || crossesFace(p, b, c, u, v, w) || crossesFace(p, c, a, u, v, w)
              || crossesFace(p, u, v, a, b, c) || crossesFace(p, v, w, a, b, c) || crossesFace(p, w, u, a, b, c)) {
              hits[a / 3] = hits[b / 3] = hits[c / 3] = hits[u / 3] = hits[v / 3] = hits[w / 3] = 1;
              if (hinges) {
                for (const hinge of hinges) {
                  const f = hinge.weights, weight = f[a / 3];
                  if (weight !== f[b / 3] || weight !== f[c / 3] || weight !== f[u / 3]
                      || weight !== f[v / 3] || weight !== f[w / 3]) hinge.active = true;
                }
              }
              count++;
              if (trial && count >= trial.limit) return count;
            }
          }
          if (!rigid) bucket.push(k);
        }
      }
    }
  }
  return count;
}

function buildPoseSurface(rest, indices, profile) {
  const count = rest.length / 13;
  const weld = new Uint32Array(count);
  const keys = new Map();
  const neighbors = Array.from({ length: count }, () => new Set());
  for (let i = 0; i < count; i++) {
    const v = 13 * i;
    // Coincident vertices driven by different bones are separate surfaces.
    const key = rest.subarray(v, v + 8).join(",");
    if (!keys.has(key)) keys.set(key, i);
    weld[i] = keys.get(key);
  }
  for (let k = 0; k < indices.length; k += 3) {
    const a = weld[indices[k]], b = weld[indices[k + 1]], c = weld[indices[k + 2]];
    neighbors[a].add(b).add(c);
    neighbors[b].add(a).add(c);
    neighbors[c].add(a).add(b);
  }
  // Match the neck cutoff in morphOffset for the six bundled rigs.
  const neck = ([13.80, 13.17, 12.82, 14.21, 13.92, 13.88][profile] ?? 14.32) + 0.68;
  const editable = new Uint8Array(count);
  for (let i = 0; i < count; i++) {
    const v = i * 13;
    const x = Math.abs(rest[v]), y = rest[v + 1];
    editable[i] = x < 4.25 && y > 1.65 && y < 15 && (x > 1.14 || y < neck);
  }
  return { editable, order: new Uint32Array(indices.length / 3), affected: new Uint8Array(count),
    hits: new Float32Array(count), cells: new Map(), bounds: new Float32Array(indices.length * 2),
    surface: new Float32Array(count * 3), weld, neighbors: neighbors.map(set => Array.from(set)), correction: new Float32Array(count * 3),
    work: new Float32Array(count * 3), normals: new Float32Array(count * 3) };
}

// Sum native bone weights down each chain. Skinning weights blend
// rotation only across the joint. The hand or foot follows rigidly.
function buildPoseHinges(mesh, profile) {
  const rigs = [
    [13, 44, 82, 77], [11, 37, 66, 85], [11, 37, 68, 87],
    [13, 39, 68, 74], [9, 35, 60, 65], [13, 44, 82, 77],
  ];
  if (!rigs[profile]) return [];
  const { bytes, rest, weld } = mesh;
  const hinges = [];
  for (const joint of ["elbow", "shoulder", "knee", "hip"]) {
    const arm = joint === "elbow" || joint === "shoulder";
    for (let side = 0; side < 2; side++) {
      const root = rigs[profile][(arm ? 0 : 2) + side];
      const first = root + Number(joint === "elbow" || joint === "knee");
      const weights = new Float32Array(weld.length);
      const members = [];
      for (let i = 0; i < weld.length; i++) {
        const v = 13 * i;
        const x = rest[v] * (side ? -1 : 1);
        const y = rest[v + 1];
        if (arm ? y < 10 || x < 0.4 : y > 11 || x < -0.5) continue;
        let weight = 0;
        for (let j = 0; j < 4; j++) {
          const bone = bytes[4 * v + 12 + j];
          if (bone >= first && bone < root + (arm ? 25 : profile === 0 || profile === 5 ? 3 : 4)) weight += rest[v + 4 + j];
        }
        if (arm && x > 5) weight = 1;
        if (weight < 0.001) continue;
        weights[i] = weight > 0.999 ? 1 : weight;
        members.push(i);
      }
      const step = { elbow: 0.07, shoulder: 0.04, knee: 0.045, hip: 0.025 }[joint];
      hinges.push({ weights, members, step, joint });
    }
  }
  return hinges;
}

// Smooth only the angle field, never the positions. Short edges on
// the inside of a bend need nearly identical rotation on both ends.
function jointWeights(mesh, hinge) {
  const { surface, neighbors, weld } = mesh;
  const weights = hinge.weights.slice();
  const edges = [];
  for (const i of hinge.members) {
    for (const j of neighbors[i]) {
      if ((j < i && weights[j]) || (weights[i] === 1 && weights[j] === 1)) continue;
      const a = i * 3, b = j * 3;
      const length = Math.hypot(surface[a] - surface[b], surface[a + 1] - surface[b + 1], surface[a + 2] - surface[b + 2]);
      edges.push({ i, j, length });
    }
  }
  for (let pass = 0; pass < 6; pass++) {
    for (const { i, j, length } of edges) {
      const diff = weights[j] - weights[i];
      const excess = Math.abs(diff) - (length + 0.001) * 0.5;
      if (excess <= 0) continue;
      const shift = Math.sign(diff) * excess * 0.5;
      if (hinge.weights[i] < 1) weights[i] += shift;
      if (hinge.weights[j] > 0 && hinge.weights[j] < 1) weights[j] -= shift;
    }
  }
  for (const i of hinge.members) weights[i] = weights[weld[i]];
  return { weights, edges };
}

function preservesJoint(edges, work) {
  for (const { i, j, length } of edges) {
    const a = i * 3, b = j * 3;
    const newLength = Math.hypot(work[a] - work[b], work[a + 1] - work[b + 1], work[a + 2] - work[b + 2]);
    if (Math.abs(newLength - length) > 0.12 * length + 0.003) return false;
  }
  return true;
}

// Rotate the whole segment around its skinning pivot. Only the original
// joint blend has fractional angles. Never scale the limb or fingers.
function clearJointFold(mesh, hinge) {
  const { surface, work, hits, normals } = mesh;
  const { members } = hinge;
  const { weights, edges } = jointWeights(mesh, hinge);
  const trial = { weights, limit: Infinity };
  let best = markPoseCrossings(mesh, surface, false, trial);
  const initial = best;
  const originalHits = hits.slice();
  if (!best) return;
  let px = 0, py = 0, pz = 0, mass = 0;
  let cx = 0, cy = 0, cz = 0, contacts = 0;
  let nx = 0, ny = 0, nz = 0;
  for (let i = 0; i < hits.length; i++) {
    const k = 3 * i, w = weights[i], blend = w * (1 - w);
    px += blend * surface[k];
    py += blend * surface[k + 1];
    pz += blend * surface[k + 2];
    mass += blend;
    if (!hits[i]) continue;
    cx += w * surface[k];
    cy += w * surface[k + 1];
    cz += w * surface[k + 2];
    contacts += w;
    nx += (1 - w) * normals[k];
    ny += (1 - w) * normals[k + 1];
    nz += (1 - w) * normals[k + 2];
  }
  if (!mass || !contacts) return;
  px /= mass;
  py /= mass;
  pz /= mass;
  const x = cx / contacts - px, y = cy / contacts - py, z = cz / contacts - pz;
  const length = Math.hypot(x, y, z);
  if (length < 0.001) return;
  let ax = y * nz - z * ny, ay = z * nx - x * nz, az = x * ny - y * nx;
  const norm = Math.hypot(ax, ay, az);
  if (norm < 0.001) return;
  ax /= norm;
  ay /= norm;
  az /= norm;
  const bx = (y * az - z * ay) / length;
  const by = (z * ax - x * az) / length;
  const bz = (x * ay - y * ax) / length;
  work.set(surface);
  let accepted;
  search: for (const angle of [hinge.step, 2 * hinge.step, 3 * hinge.step]) {
    for (const [u, v, w] of [[ax, ay, az], [bx, by, bz], [-bx, -by, -bz], [-ax, -ay, -az]]) {
      for (const i of members) {
        const k = 3 * i, t = angle * weights[i];
        const a = surface[k] - px, b = surface[k + 1] - py, c = surface[k + 2] - pz;
        const sin = Math.sin(t), cos = Math.cos(t);
        const dot = (1 - cos) * (a * u + b * v + c * w);
        work[k] = px + a * cos + (v * c - w * b) * sin + dot * u;
        work[k + 1] = py + b * cos + (w * a - u * c) * sin + dot * v;
        work[k + 2] = pz + c * cos + (u * b - v * a) * sin + dot * w;
      }
      if (!preservesJoint(edges, work)) continue;
      trial.limit = best;
      const count = markPoseCrossings(mesh, work, false, trial);
      // A partial improvement must stay within the original contact
      // neighborhood. Never trade a collision for one elsewhere.
      if (count < best && count <= initial * 0.55) {
        if (count && hits.some((hit, i) => hit && !originalHits[i]
          && !mesh.neighbors[i].some(j => originalHits[j]))) continue;
        best = count;
        for (const i of members) {
          const k = 3 * i;
          for (let a = k; a < k + 3; a++) mesh.correction[a] = work[a] - mesh.posed[a];
        }
        accepted = [angle, u, v, w];
        if (!count) break search;
      }
    }
  }
  if (accepted) recordTurn(mesh.turns, members, weights, ...accepted);
}

// Compose the accepted rotations in posed space. The shader uses
// the same rotation for the surface normal and any slider displacement.
function recordTurn(turns, members, weights, angle, u, v, w) {
  for (const i of members) {
    const k = i * 4, half = angle * weights[i] / 2;
    const s = Math.sin(half), c = Math.cos(half);
    const x = turns[k], y = turns[k + 1], z = turns[k + 2], r = turns[k + 3];
    turns[k] = c * x + s * (r * u + v * z - w * y);
    turns[k + 1] = c * y + s * (r * v + w * x - u * z);
    turns[k + 2] = c * z + s * (r * w + u * y - v * x);
    turns[k + 3] = c * r - s * (u * x + v * y + w * z);
  }
}

function resolvePose(mesh) {
  const { posed, surface, correction, work, normals, neighbors, weld, editable, hits } = mesh;
  surface.set(posed);
  correction.fill(0);
  mesh.turns ??= new Float32Array(weld.length * 4);
  mesh.turns.fill(0);
  for (let k = 3; k < mesh.turns.length; k += 4) mesh.turns[k] = 1;
  // Relax a narrow strip around each crossing. Keep the least intersecting
  // result and stop before a deep overlap can collapse a joint.
  mesh.affected.fill(0);
  let best = Infinity;
  for (let round = 0; round <= 6; round++) {
    const count = markPoseCrossings(mesh, surface, round > 0);
    if (count < best) {
      best = count;
      for (let k = 0; k < surface.length; k++) correction[k] = surface[k] - posed[k];
    }
    if (!count || round === 6) break;
    for (let ring = 0; ring < 4; ring++) {
      for (let i = 0; i < hits.length; i++) {
        if (hits[i] < 1 - ring * 0.2 - 0.01) continue;
        for (const j of neighbors[i]) hits[j] = Math.max(hits[j], hits[i] - 0.2);
      }
    }
    for (let pass = 0; pass < 12; pass++) {
      work.set(surface);
      for (let i = 0; i < hits.length; i++) {
        if (!editable[i] || !hits[i] || !neighbors[i].length) continue;
        mesh.affected[i] = 1;
        const p = i * 3;
        for (let axis = 0; axis < 3; axis++) {
          const k = p + axis;
          let sum = 0;
          for (const j of neighbors[i]) sum += surface[j * 3 + axis];
          const target = sum / neighbors[i].length - normals[k] * (0.019 / (1 + round * 0.45));
          work[k] += 0.62 * hits[i] * (target - surface[k]);
        }
        const x = work[p] - posed[p], y = work[p + 1] - posed[p + 1], z = work[p + 2] - posed[p + 2];
        const distance = Math.sqrt(x * x + y * y + z * z);
        if (distance > 0.65) {
          for (let k = p; k < p + 3; k++) work[k] = posed[k] + (work[k] - posed[k]) * 0.65 / distance;
        }
      }
      surface.set(work);
    }
  }
  for (let i = 0; i < weld.length; i++) {
    for (let a = 0; a < 3; a++) {
      const k = weld[i] * 3 + a;
      correction[i * 3 + a] = correction[k];
    }
  }
  mesh.hinges ??= buildPoseHinges(mesh, mesh.profile);
  if (!mesh.hinges.length) return;
  // Detect fixed hand/head contacts as well as folds left after the
  // skin pass. Skip joints that cannot change any intersecting pair.
  for (let k = 0; k < surface.length; k++) surface[k] = posed[k] + correction[k];
  mesh.affected.fill(0);
  for (const hinge of mesh.hinges) {
    hinge.active = false;
    for (const i of hinge.members) mesh.affected[i] = 1;
  }
  markPoseCrossings(mesh, surface, true, null, mesh.hinges);
  for (const hinge of mesh.hinges) {
    if (!hinge.active) continue;
    for (let k = 0; k < surface.length; k++) surface[k] = posed[k] + correction[k];
    clearJointFold(mesh, hinge);
  }
}

function readMorphMesh(gl, profile) {
  const bytes = new Uint8Array(gl.getBufferParameter(gl.ARRAY_BUFFER, gl.BUFFER_SIZE));
  gl.getBufferSubData(gl.ARRAY_BUFFER, 0, bytes);
  const rest = new Float32Array(bytes.buffer);
  const count = bytes.length / 52;
  const indices = new Uint32Array(gl.getBufferParameter(gl.ELEMENT_ARRAY_BUFFER, gl.BUFFER_SIZE) / 4);
  gl.getBufferSubData(gl.ELEMENT_ARRAY_BUFFER, 0, indices);
  const bindHeads = new Int32Array(65536).fill(-1);
  const bindNext = new Int32Array(count);
  for (let i = 0; i < count; i++) {
    const v = i * 13;
    const h = morphCell(Math.floor(rest[v] / morphCellWidth), Math.floor(rest[v + 1] / morphCellWidth), Math.floor(rest[v + 2] / morphCellWidth));
    bindNext[i] = bindHeads[h];
    bindHeads[h] = i;
  }
  return {
    profile, bytes, rest, indices, bindHeads, bindNext, ...buildPoseSurface(rest, indices, profile),
    seeds: new Float32Array(count), patch: new Float32Array(count),
    heads: new Int32Array(65536), next: new Int32Array(count),
    posed: new Float32Array(count * 3), contacts: new Float32Array(count * 4),
    buffer: gl.createBuffer(), poses: [],
  };
}

// Only surfaces separated in bind space can be opposing sides of a
// new fold. Include the whole mesh as obstacles, even fixed extremities.
function updateMorphContacts(mesh) {
  const { rest, posed, heads, next, contacts, indices, seeds, patch } = mesh;
  const radius = 0.56;
  heads.fill(-1);
  for (let i = 0; i < next.length; i++) {
    const p = i * 3;
    const h = morphCell(Math.floor(posed[p] / radius), Math.floor(posed[p + 1] / radius), Math.floor(posed[p + 2] / radius));
    next[i] = heads[h];
    heads[h] = i;
  }

  seeds.fill(0);
  for (let i = 0; i < next.length; i++) {
    const v = i * 13, p = i * 3;
    if (Math.abs(rest[v]) >= 4.25 || rest[v + 1] <= 1.65 || rest[v + 1] >= 15) continue;
    const x = posed[p], y = posed[p + 1], z = posed[p + 2];
    let best = radius * radius;
    const endX = Math.floor(x / radius) + 1;
    const endY = Math.floor(y / radius) + 1;
    const endZ = Math.floor(z / radius) + 1;
    search: for (let a = endX - 2; a <= endX; a++) {
      for (let b = endY - 2; b <= endY; b++) {
        for (let c = endZ - 2; c <= endZ; c++) {
          for (let j = heads[morphCell(a, b, c)]; j >= 0; j = next[j]) {
            const q = j * 3;
            const d = (x - posed[q]) ** 2 + (y - posed[q + 1]) ** 2 + (z - posed[q + 2]) ** 2;
            if (d >= best) continue;
            const u = j * 13;
            const bind = (rest[v] - rest[u]) ** 2 + (rest[v + 1] - rest[u + 1]) ** 2 + (rest[v + 2] - rest[u + 2]) ** 2;
            // Short folds also need protection if skinning compressed
            // them sharply. Ignore coincident vertices along UV seams.
            if (bind < 0.04 ** 2) continue;
            best = Math.min(best, d * Math.max(1, 0.72 ** 2 / bind));
            if (best <= 0.30 ** 2) break search;
          }
        }
      }
    }
    seeds[i] = Math.min(1, (radius - Math.sqrt(best)) / (radius - 0.30));
  }

  // A calf or thigh triangle can span over a unit. Moving even its
  // distant corner can push the whole face through the opposing limb.
  // Expand exactly one ring, independent of the order of the triangles.
  patch.set(seeds);
  for (let k = 0; k < indices.length; k += 3) {
    const a = indices[k], b = indices[k + 1], c = indices[k + 2];
    const weight = Math.max(seeds[a], seeds[b], seeds[c]);
    if (weight > patch[a]) patch[a] = weight;
    if (weight > patch[b]) patch[b] = weight;
    if (weight > patch[c]) patch[c] = weight;
  }

  // Spread the patch in bind space so UV seams share a continuous
  // falloff. Supply its gradient for the shader's normal calculation.
  contacts.fill(0);
  for (let i = 0; i < next.length; i++) {
    if (!patch[i]) continue;
    if (patch[i] < 1 && contacts[i * 4] >= morphReach * patch[i]) continue;
    const strength = morphReach * patch[i];
    const v = i * 13;
    const ax = Math.floor(rest[v] / morphCellWidth), ay = Math.floor(rest[v + 1] / morphCellWidth), az = Math.floor(rest[v + 2] / morphCellWidth);
    for (let a = ax - 2; a <= ax + 2; a++) {
      for (let b = ay - 2; b <= ay + 2; b++) {
        for (let c = az - 2; c <= az + 2; c++) {
          for (let j = mesh.bindHeads[morphCell(a, b, c)]; j >= 0; j = mesh.bindNext[j]) {
            const u = j * 13, k = j * 4;
            if (contacts[k] >= strength) continue;
            const dx = rest[u] - rest[v], dy = rest[u + 1] - rest[v + 1], dz = rest[u + 2] - rest[v + 2];
            const distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (strength - distance <= contacts[k]) continue;
            contacts[k] = strength - distance;
            const inverse = 1 / Math.max(distance, 0.001);
            contacts[k + 1] = dx * inverse;
            contacts[k + 2] = dy * inverse;
            contacts[k + 3] = dz * inverse;
          }
        }
      }
    }
  }
}

function createMorphContacts(gl, boneCache, scaleCache) {
  const meshes = new WeakMap();
  const uploads = boneCache || new WeakMap();
  const scales = scaleCache || new WeakMap();
  // Save the two bone palettes and worldScale before Emscripten reuses the heap view.
  // Reading hundreds of individual uniforms back would stall every draw.
  const uniform4fv = gl.uniform4fv.bind(gl);
  gl.uniform4fv = function (location, data, offset = 0, length = 0) {
    const count = length || data.length - offset;
    if (location && count >= 240 && count <= 440 && data.subarray) {
      let copy = uploads.get(location);
      if (copy?.length !== count) {
        copy = new Float32Array(count);
        uploads.set(location, copy);
      }
      copy.set(data.subarray(offset, offset + count));
    }
    return uniform4fv(...arguments);
  };
  const uniform1f = gl.uniform1f.bind(gl);
  gl.uniform1f = function (location, value) {
    if (location) scales.set(location, value);
    return uniform1f(location, value);
  };

  function matches(a, b) {
    if (a?.length !== b.length) return false;
    for (let i = 0; i < b.length; i++) if (a[i] !== b[i]) return false;
    return true;
  }

  return function bindContacts(program, locations, morphing, profile) {
    if (window.disableHeavyMorphContacts) {
      // Zero-readback fast path for mobile/WebView: bind neutral quaternion (0,0,0,1),
      // zero pose correction (0,0,0), and zero contact gap (0,0,0,0) as constant
      // vertex attributes so all GPU body morph sliders stay responsive without stalling.
      gl.disableVertexAttribArray(5);
      gl.vertexAttrib4f(5, 0, 0, 0, 1);
      gl.disableVertexAttribArray(6);
      gl.vertexAttrib3f(6, 0, 0, 0);
      gl.disableVertexAttribArray(7);
      gl.vertexAttrib4f(7, 0, 0, 0, 0);
      return false;
    }
    const uniforms = GL.programInfos[program.name]?.uniforms;
    if (!uniforms?.boneTransforms1 || !uniforms.boneTransforms2) return false;
    const rotations = uploads.get(GL.uniforms[uniforms.boneTransforms1[1]]);
    const duals = uploads.get(GL.uniforms[uniforms.boneTransforms2[1]]);
    if (!rotations || rotations.length !== duals?.length) return false;

    const position = gl.getAttribLocation(program, "inPosition");
    const source = gl.getVertexAttrib(position, gl.VERTEX_ATTRIB_ARRAY_BUFFER_BINDING);
    const previous = gl.getParameter(gl.ARRAY_BUFFER_BINDING);
    const scale = Math.max(gl.getUniform(program, locations.scale), 0.001);
    let mesh = meshes.get(source);
    if (!mesh) {
      gl.bindBuffer(gl.ARRAY_BUFFER, source);
      mesh = readMorphMesh(gl, profile);
      meshes.set(source, mesh);
    }
    // Characters can share their native vertex buffer. Reuse an old
    // slot only after it has gone unused for a complete rendered frame.
    const now = (document.timeline && document.timeline.currentTime != null)
      ? document.timeline.currentTime
      : (typeof performance !== "undefined" ? Math.floor(performance.now() / 16) : 0);
    if (mesh.frame !== now) {
      mesh.previousFrame = mesh.frame;
      mesh.frame = now;
    }
    let pose = mesh.poses.find(entry => entry.scale === scale
      && matches(entry.rotations, rotations) && matches(entry.duals, duals));
    if (!pose) {
      pose = mesh.poses.find(entry => entry.frame !== now && entry.frame !== mesh.previousFrame);
      if (!pose) {
        pose = { buffer: gl.createBuffer(), turns: gl.createBuffer() };
        mesh.poses.push(pose);
      }
      if (mesh.contactPose === pose) mesh.contactPose = null;
      skinMorphVertices(mesh, rotations, duals, scale);
      resolvePose(mesh);
      gl.bindBuffer(gl.ARRAY_BUFFER, pose.buffer);
      gl.bufferData(gl.ARRAY_BUFFER, mesh.correction, gl.DYNAMIC_DRAW);
      gl.bindBuffer(gl.ARRAY_BUFFER, pose.turns);
      gl.bufferData(gl.ARRAY_BUFFER, mesh.turns, gl.DYNAMIC_DRAW);
      pose.correction = mesh.correction.slice();
      pose.rotations = rotations.slice();
      pose.duals = duals.slice();
      pose.scale = scale;
    }
    pose.frame = now;
    gl.bindBuffer(gl.ARRAY_BUFFER, pose.turns);
    gl.vertexAttribPointer(5, 4, gl.FLOAT, false, 0, 0);
    gl.enableVertexAttribArray(5);
    // Slot 6 corrects the base pose on all characters. Only the morph
    // target needs the contact falloff in slot 7.
    gl.bindBuffer(gl.ARRAY_BUFFER, pose.buffer);
    gl.vertexAttribPointer(6, 3, gl.FLOAT, false, 0, 0);
    gl.enableVertexAttribArray(6);
    if (morphing) {
      gl.bindBuffer(gl.ARRAY_BUFFER, mesh.buffer);
      if (mesh.contactPose !== pose) {
        skinMorphVertices(mesh, rotations, duals, scale);
        updateMorphContacts(mesh);
        const original = mesh.contacts.slice();
        for (let i = 0; i < mesh.posed.length; i++) mesh.posed[i] += pose.correction[i];
        updateMorphContacts(mesh);
        // Keep the tighter clearance on either side of the adjustment.
        for (let k = 0; k < original.length; k += 4) {
          if (original[k] > mesh.contacts[k]) mesh.contacts.set(original.subarray(k, k + 4), k);
        }
        gl.bufferData(gl.ARRAY_BUFFER, mesh.contacts, gl.DYNAMIC_DRAW);
        mesh.contactPose = pose;
      }
      gl.vertexAttribPointer(7, 4, gl.FLOAT, false, 0, 0);
      gl.enableVertexAttribArray(7);
    }
    gl.bindBuffer(gl.ARRAY_BUFFER, previous);
    return true;
  };
}

function bodyMorphRootSignature(gl, program, locations, boneCache) {
  let uniformLocations = locations.get(program);
  if (uniformLocations === undefined) {
    uniformLocations = {
      scale: gl.getUniformLocation(program, "worldScale"),
      rootRotation: gl.getUniformLocation(program, "boneTransforms1[0]"),
      rootTranslation: gl.getUniformLocation(program, "boneTransforms2[0]"),
      parts0: gl.getUniformLocation(program, "bodyPartMorphs0"),
      parts1: gl.getUniformLocation(program, "bodyPartMorphs1"),
      parts2: gl.getUniformLocation(program, "bodyPartMorphs2"),
      enabled: gl.getUniformLocation(program, "bodyMorphEnabled"),
      profile: gl.getUniformLocation(program, "bodyMorphProfile"),
    };
    locations.set(program, uniformLocations);
  }
  if (uniformLocations.rootRotation === null || uniformLocations.rootTranslation === null) return null;
  // Prefer zero-stall JS-cached bone palette uploaded by gl.uniform4fv before calling gl.getUniform.
  if (boneCache && typeof GL !== "undefined" && GL.programInfos && GL.uniforms) {
    const uniforms = GL.programInfos[program.name]?.uniforms;
    const rotArr = uniforms?.boneTransforms1 && boneCache.get(GL.uniforms[uniforms.boneTransforms1[1]]);
    const transArr = uniforms?.boneTransforms2 && boneCache.get(GL.uniforms[uniforms.boneTransforms2[1]]);
    if (rotArr && transArr && rotArr.length >= 4 && transArr.length >= 4) {
      return [
        rotArr[0], rotArr[1], rotArr[2], rotArr[3],
        transArr[0], transArr[1], transArr[2], transArr[3],
      ];
    }
  }
  const rotation = gl.getUniform(program, uniformLocations.rootRotation);
  const translation = gl.getUniform(program, uniformLocations.rootTranslation);
  if (!rotation || !translation) return null;
  return [...Array.from(rotation).slice(0, 4), ...Array.from(translation).slice(0, 4)];
}

function isBodyMorphContourProgram(gl, program, cache) {
  const cached = cache.get(program);
  if (cached !== undefined) return cached;
  const isContour = (gl.getAttachedShaders(program) || []).some((shader) => {
    if (gl.getShaderParameter(shader, gl.SHADER_TYPE) !== gl.VERTEX_SHADER) return false;
    const source = gl.getShaderSource(shader) || "";
    return source.includes("0.05 * (morphNormal") || source.includes("0.05 * (inNormal");
  });
  cache.set(program, isContour);
  return isContour;
}

function applyBodyMorphUniform(gl, program, values, profile, enabled, locations) {
  let uniformLocations = locations.get(program);
  if (uniformLocations === undefined) {
    uniformLocations = {
      parts0: gl.getUniformLocation(program, "bodyPartMorphs0"),
      parts1: gl.getUniformLocation(program, "bodyPartMorphs1"),
      parts2: gl.getUniformLocation(program, "bodyPartMorphs2"),
      enabled: gl.getUniformLocation(program, "bodyMorphEnabled"),
      profile: gl.getUniformLocation(program, "bodyMorphProfile"),
    };
    locations.set(program, uniformLocations);
  }
  if (uniformLocations.parts0 !== null) gl.uniform4f(uniformLocations.parts0, values[0], values[1], values[2], values[3]);
  if (uniformLocations.parts1 !== null) gl.uniform4f(uniformLocations.parts1, values[4], values[5], values[6], values[7]);
  if (uniformLocations.parts2 !== null) gl.uniform4f(uniformLocations.parts2, values[8], 0, 0, 0);
  if (uniformLocations.enabled !== null) gl.uniform1f(uniformLocations.enabled, enabled ? 1 : 0);
  if (uniformLocations.profile !== null) gl.uniform1f(uniformLocations.profile, profile);
}

window.initWasmFunctions = initWasmFunctions;
