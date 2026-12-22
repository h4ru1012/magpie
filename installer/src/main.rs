#![windows_subsystem = "windows"]
//! Magpie's own setup program for Windows.
//!
//! * with the app inside: installs or updates it (window, or `--silent`)
//! * without it (`uninstall.exe`): removes it
//!
//! `--wait <pid>` waits for the running app to end, `--run` starts the app afterwards.
//! `--dir <folder>` picks the folder. `--no-integrate`, or MAGPIE_SETUP_TEST in the environment (which
//! also reaches an update started by the app), leaves shortcuts, the app list and the old MSI alone.

mod job;
mod ours;
mod payload;
mod system;

use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::sync::mpsc::{Receiver, channel};
use std::time::Duration;

use eframe::egui::{self, Align, Color32, CornerRadius, FontData, FontDefinitions, FontFamily, Layout, RichText, Stroke, Vec2};
use job::{Fail, Install};
use payload::Payload;
use system::EXE;

const ICON: &[u8] = include_bytes!("../../desktop/src/main/resources/magpie.png");
const INK: Color32 = Color32::from_rgb(0x11, 0x11, 0x11);
const GRAY: Color32 = Color32::from_rgb(0x6b, 0x6b, 0x6b);
const BLUE: Color32 = Color32::from_rgb(0x2f, 0x6b, 0xff);

struct Args {
    silent: bool,
    update: bool,
    run: bool,
    integrate: bool,
    data: bool,
    wait: Option<u32>,
    dir: Option<PathBuf>,
}

fn args() -> Args {
    let mut a = Args { silent: false, update: false, run: false, integrate: std::env::var_os("MAGPIE_SETUP_TEST").is_none(), data: false, wait: None, dir: None };
    let mut it = std::env::args_os().skip(1);
    while let Some(s) = it.next() {
        match s.to_str().unwrap_or("") {
            "--silent" => a.silent = true,
            "--update" => a.update = true,
            "--run" => a.run = true,
            "--no-integrate" => a.integrate = false,
            "--delete-data" => a.data = true,
            "--wait" => a.wait = it.next().and_then(|v| v.to_str()?.parse().ok()),
            "--dir" => a.dir = it.next().map(PathBuf::from),
            _ => {}
        }
    }
    a
}

fn t(ko: &'static str, en: &'static str) -> &'static str {
    if system::korean() { ko } else { en }
}

fn main() {
    let a = args();
    let me = std::env::current_exe().unwrap();
    let payload = payload::find(&me).unwrap_or(None);

    // The uninstaller sits in the folder it has to delete: carry on from a copy elsewhere.
    if payload.is_none() && a.dir.is_none() {
        let home = me.parent().unwrap().to_path_buf();
        let copy = std::env::temp_dir().join(format!("magpie-uninstall-{}.exe", std::process::id()));
        if std::fs::copy(&me, &copy).is_ok() {
            // The copy waits for this process: a running program keeps its folder from being deleted.
            let _ = std::process::Command::new(&copy)
                .args(std::env::args_os().skip(1))
                .arg("--dir")
                .arg(home)
                .args(["--wait", &std::process::id().to_string()])
                .current_dir(std::env::temp_dir())
                .spawn();
        }
        return;
    }

    // Closing the app starts a pending update. When it was this uninstaller or a setup the user
    // opened that closed it, that update must give way.
    let gives_way = a.update || a.silent;
    if !system::only_one(Duration::from_secs(if gives_way { 0 } else { 20 })) {
        if !gives_way {
            rfd::MessageDialog::new()
                .set_title(system::app_name())
                .set_description(t("다른 설치가 진행 중입니다. 끝난 뒤 다시 실행해 주세요.", "Another setup is running. Try again when it is done."))
                .show();
        }
        std::process::exit(3);
    }
    if let Some(pid) = a.wait {
        system::wait(pid, Duration::from_secs(60));
    }
    let dir = a.dir.clone().unwrap_or_else(system::default_dir);
    let removing = payload.is_none();
    let code = if a.silent { silent(&a, payload, &dir) } else { window(a, payload, dir) };
    if removing {
        system::delete_me_later();
    }
    std::process::exit(code);
}

fn silent(a: &Args, payload: Option<Payload>, dir: &Path) -> i32 {
    let r = match &payload {
        Some(p) => job::install(p, &options(a, dir), &|_| {}),
        None => job::uninstall(dir, a.data, true, a.integrate),
    };
    if let Err(e) = &r {
        let text = match e {
            Fail::Running => "the app is still running".to_string(),
            Fail::Other(s) => s.clone(),
        };
        let _ = std::fs::write(std::env::temp_dir().join("magpie-setup.log"), text);
    }
    // Also after a failed update: the old version is still there and the user expects the app back.
    if a.run && dir.join(EXE).is_file() {
        system::start(&dir.join(EXE));
    }
    r.is_err() as i32
}

/// Updates keep the choices of the first install.
fn options(a: &Args, dir: &Path) -> Install {
    let desktop = if system::installed().is_some() { system::has_desktop_shortcut() } else { !a.update };
    Install { dir: dir.into(), desktop, close_app: true, integrate: a.integrate }
}

enum Step {
    Ready,
    Working(f32),
    AskClose,
    Done,
    Failed(String),
}

enum Msg {
    Progress(f32),
    End(Result<(), Fail>),
}

struct App {
    a: Args,
    payload: Option<Arc<Payload>>,
    before: Option<String>,
    dir: PathBuf,
    desktop: bool,
    data: bool,
    run: bool,
    step: Step,
    rx: Option<Receiver<Msg>>,
    icon: egui::TextureHandle,
}

fn window(a: Args, payload: Option<Payload>, dir: PathBuf) -> i32 {
    let icon = eframe::icon_data::from_png_bytes(ICON).unwrap();
    let title = match (&payload, a.update) {
        (None, _) => t("까치 제거", "Remove Magpie"),
        (_, true) => t("까치 업데이트", "Updating Magpie"),
        _ => t("까치 설치", "Magpie Setup"),
    };
    let o = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default().with_inner_size([460.0, 430.0]).with_resizable(false).with_maximize_button(false).with_icon(Arc::new(icon.clone())),
        centered: true,
        ..Default::default()
    };
    let r = eframe::run_native(
        title,
        o,
        Box::new(move |cc| {
            style(&cc.egui_ctx);
            let img = egui::ColorImage::from_rgba_unmultiplied([icon.width as usize, icon.height as usize], &icon.rgba);
            let icon = cc.egui_ctx.load_texture("icon", img, egui::TextureOptions::LINEAR);
            let first = options(&a, &dir);
            let mut app = App {
                before: system::installed().map(|(_, v)| v),
                payload: payload.map(Arc::new),
                desktop: first.desktop,
                data: a.data,
                run: true,
                dir,
                step: Step::Ready,
                rx: None,
                icon,
                a,
            };
            if app.a.update {
                app.start(&cc.egui_ctx, true);
            }
            Ok(Box::new(app))
        }),
    );
    r.is_err() as i32
}

fn style(ctx: &egui::Context) {
    let win = std::env::var("WINDIR").unwrap_or(r"C:\Windows".into());
    let mut fonts = FontDefinitions::default();
    let mut names = vec![];
    // Latin first: Korean fonts draw '\' as a won sign, which mangles paths.
    for (key, file) in [("latin", "segoeui.ttf"), ("kr", "malgun.ttf")] {
        if let Ok(b) = std::fs::read(format!(r"{win}\Fonts\{file}")) {
            fonts.font_data.insert(key.into(), Arc::new(FontData::from_owned(b)));
            names.push(key.to_string());
        }
    }
    let list = fonts.families.entry(FontFamily::Proportional).or_default();
    list.splice(0..0, names);
    ctx.set_fonts(fonts);
    ctx.set_theme(egui::Theme::Light);
    ctx.all_styles_mut(|s| {
        s.spacing.button_padding = Vec2::new(16.0, 9.0);
        s.spacing.item_spacing = Vec2::new(8.0, 10.0);
        s.visuals.panel_fill = Color32::WHITE;
        s.visuals.override_text_color = Some(INK);
        s.visuals.selection.bg_fill = BLUE;
        for w in [&mut s.visuals.widgets.inactive, &mut s.visuals.widgets.hovered, &mut s.visuals.widgets.active] {
            w.corner_radius = CornerRadius::same(10);
        }
    });
}

impl App {
    fn start(&mut self, ctx: &egui::Context, close_app: bool) {
        let (tx, rx) = channel();
        self.rx = Some(rx);
        self.step = Step::Working(0.0);
        let ctx = ctx.clone();
        let (payload, dir, data, integrate, desktop) = (self.payload.clone(), self.dir.clone(), self.data, self.a.integrate, self.desktop);
        std::thread::spawn(move || {
            let shown = std::cell::Cell::new(-1);
            let r = match payload {
                Some(p) => job::install(&p, &Install { dir, desktop, close_app, integrate }, &|f| {
                    let percent = (f * 100.0) as i32;
                    if percent != shown.replace(percent) {
                        let _ = tx.send(Msg::Progress(f));
                        ctx.request_repaint();
                    }
                }),
                None => job::uninstall(&dir, data, close_app, integrate),
            };
            let _ = tx.send(Msg::End(r));
            ctx.request_repaint();
        });
    }

    fn main_button(&self, ui: &mut egui::Ui, text: &str) -> bool {
        let b = egui::Button::new(RichText::new(text).size(15.0).color(Color32::WHITE)).fill(INK).min_size(Vec2::new(ui.available_width(), 44.0));
        ui.add(b).clicked()
    }

    fn quiet_button(ui: &mut egui::Ui, text: &str) -> bool {
        let b = egui::Button::new(RichText::new(text).size(13.0)).fill(Color32::WHITE).stroke(Stroke::new(1.0, Color32::from_gray(210)));
        ui.add(b).clicked()
    }
}

impl eframe::App for App {
    fn ui(&mut self, ui: &mut egui::Ui, _: &mut eframe::Frame) {
        let ctx = ui.ctx().clone();
        while let Some(m) = self.rx.as_ref().and_then(|r| r.try_recv().ok()) {
            self.step = match m {
                Msg::Progress(f) => Step::Working(f),
                Msg::End(Ok(())) => Step::Done,
                Msg::End(Err(Fail::Running)) => Step::AskClose,
                Msg::End(Err(Fail::Other(s))) => Step::Failed(s),
            };
        }
        // Closing the window ends the program, and with it the thread that is swapping folders.
        if matches!(self.step, Step::Working(_)) && ctx.input(|i| i.viewport().close_requested()) {
            ctx.send_viewport_cmd(egui::ViewportCommand::CancelClose);
        }
        let removing = self.payload.is_none();
        if self.a.update && matches!(self.step, Step::Done) {
            if self.a.run {
                system::start(&self.dir.join(EXE));
            }
            std::process::exit(0);
        }

        egui::Frame::new().fill(Color32::WHITE).inner_margin(28.0).show(ui, |ui| {
            ui.set_min_size(ui.available_size());
            ui.vertical_centered(|ui| {
                ui.image((self.icon.id(), Vec2::splat(96.0)));
                ui.label(RichText::new(system::app_name()).size(26.0).strong());
                let version = match (&self.payload, &self.before) {
                    (Some(p), Some(b)) if *b != p.version => format!("{b} → {}", p.version),
                    (Some(p), _) => p.version.clone(),
                    (None, b) => b.clone().unwrap_or_default(),
                };
                ui.label(RichText::new(version).size(13.0).color(GRAY));
            });
            ui.add_space(8.0);
            match &self.step {
                Step::Ready if removing => {
                    ui.label(t("이 컴퓨터에서 까치를 지웁니다. 받은 영상은 그대로 둡니다.", "Removes Magpie from this computer. Your videos stay."));
                    ui.checkbox(&mut self.data, t("설정, 로그인 정보, 받기 도구도 지우기", "Also delete settings, logins and tools"));
                    ui.with_layout(Layout::bottom_up(Align::Center), |ui| {
                        if self.main_button(ui, t("제거", "Remove")) {
                            self.start(&ctx, false);
                        }
                    });
                }
                Step::Ready => {
                    ui.horizontal(|ui| {
                        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                            if Self::quiet_button(ui, t("바꾸기", "Change")) && let Some(d) = rfd::FileDialog::new().pick_folder() {
                                self.dir = job::own_folder(&d);
                            }
                            ui.with_layout(Layout::left_to_right(Align::Center), |ui| {
                                ui.add(egui::Label::new(RichText::new(self.dir.display().to_string()).size(12.0).color(GRAY)).truncate());
                            });
                        });
                    });
                    ui.checkbox(&mut self.desktop, t("바탕 화면에 바로가기 만들기", "Put a shortcut on the desktop"));
                    ui.with_layout(Layout::bottom_up(Align::Center), |ui| {
                        let text = if self.before.is_some() { t("업데이트", "Update") } else { t("설치", "Install") };
                        if self.main_button(ui, text) {
                            self.start(&ctx, false);
                        }
                    });
                }
                Step::Working(f) => {
                    ui.label(if removing { t("지우는 중", "Removing") } else { t("설치하는 중", "Installing") });
                    ui.add(egui::ProgressBar::new(*f).fill(BLUE).desired_height(8.0));
                }
                Step::AskClose => {
                    ui.label(t("까치가 켜져 있습니다. 받고 있는 영상이 있으면 취소됩니다.", "Magpie is open. Downloads in progress will be cancelled."));
                    ui.with_layout(Layout::bottom_up(Align::Center), |ui| {
                        if self.main_button(ui, t("까치를 끄고 계속", "Close it and continue")) {
                            self.start(&ctx, true);
                        }
                    });
                }
                Step::Failed(s) => {
                    ui.label(t("끝내지 못했습니다.", "That did not work."));
                    ui.label(RichText::new(s.as_str()).size(12.0).color(Color32::from_rgb(0xc6, 0x28, 0x28)));
                    ui.with_layout(Layout::bottom_up(Align::Center), |ui| {
                        if self.main_button(ui, t("다시 시도", "Try again")) {
                            self.start(&ctx, true);
                        }
                    });
                }
                Step::Done => {
                    ui.label(if removing { t("까치를 지웠습니다.", "Magpie is gone.") } else { t("설치했습니다.", "All set.") });
                    if !removing {
                        ui.checkbox(&mut self.run, t("지금 까치 열기", "Open Magpie now"));
                    }
                    ui.with_layout(Layout::bottom_up(Align::Center), |ui| {
                        if self.main_button(ui, t("닫기", "Close")) {
                            if !removing && self.run {
                                system::start(&self.dir.join(EXE));
                            }
                            ctx.send_viewport_cmd(egui::ViewportCommand::Close);
                        }
                    });
                }
            }
        });
    }
}
