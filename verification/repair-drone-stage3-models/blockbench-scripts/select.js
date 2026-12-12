const p = ModelProject.all.find((x) => x.name === params.project); if (!p) throw new Error('no project ' + params.project); p.select(); return Project.name;
